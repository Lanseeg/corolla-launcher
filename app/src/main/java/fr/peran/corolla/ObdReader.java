package fr.peran.corolla;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ObdReader implements AutoCloseable {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private static final Pattern HEX = Pattern.compile("[0-9A-F]+");
    private final BluetoothDevice device;
    private final Listener listener;
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor();
    private volatile boolean closed;
    private BluetoothSocket socket;
    private Thread worker;

    interface Listener {
        void receive(ObdReader reader, Sample reading, String status);
    }

    static final class Sample {
        final Integer speed;
        final Double rpm;
        final Double fuelRate;
        final Integer temperature;

        Sample(Integer speed, Double rpm, Double fuelRate, Integer temperature) {
            this.speed = speed;
            this.rpm = rpm;
            this.fuelRate = fuelRate;
            this.temperature = temperature;
        }
    }

    ObdReader(BluetoothDevice device, Listener listener) {
        this.device = device;
        this.listener = listener;
    }

    void start() {
        worker = new Thread(this::run, "Corolla-OBD");
        worker.start();
    }

    private void run() {
        try {
            BluetoothSocket connection = device.createRfcommSocketToServiceRecord(SPP);
            synchronized (this) {
                if (closed) {
                    connection.close();
                    return;
                }
                socket = connection;
            }
            ScheduledFuture<?> connectTimeout = deadline(connection, 10000);
            try {
                connection.connect();
            } finally {
                connectTimeout.cancel(false);
            }
            InputStream in = connection.getInputStream();
            OutputStream out = connection.getOutputStream();
            command(connection, in, out, "ATZ", 4000);
            for (String setup : new String[]{"ATE0", "ATL0", "ATS0", "ATH0", "ATSP0"}) {
                String response = command(connection, in, out, setup, 2000);
                if (!response.toUpperCase(Locale.ROOT).contains("OK")) throw new IOException("ELM327");
            }
            long supported = supportMask(command(connection, in, out, "0100", 12000), "00");
            if (supported < 0) throw new IOException("No OBD mode 01 response");
            long mask20 = (supported & 1) != 0
                    ? supportMask(command(connection, in, out, "0120", 2500), "20") : 0;
            long mask40 = mask20 >= 0 && (mask20 & 1) != 0
                    ? supportMask(command(connection, in, out, "0140", 2500), "40") : 0;
            boolean speedSupported = supports(supported, 0x0d);
            boolean rpmSupported = supports(supported, 0x0c);
            boolean fuelSupported = supports(mask40, 0x5e - 0x40);
            boolean ambientSupported = supports(mask40, 0x46 - 0x40);
            Integer temperature = null;
            for (int tick = 0; !closed; tick = (tick + 1) % 10) {
                Integer speed = speedSupported ? value(connection, in, out, "0D", 1) : null;
                Integer rpm = rpmSupported ? value(connection, in, out, "0C", 2) : null;
                Integer fuel = fuelSupported ? value(connection, in, out, "5E", 2) : null;
                if (ambientSupported && tick == 0) {
                    Integer ambient = value(connection, in, out, "46", 1);
                    temperature = ambient == null ? null : ambient - 40;
                }
                Sample sample = new Sample(speed, rpm == null ? null : rpm / 4.0,
                        fuel == null ? null : fuel * 0.05, temperature);
                if (!closed) listener.receive(this, sample,
                        speed == null && rpm == null && fuel == null && temperature == null
                                ? "OBD · No readings available" : "OBD data");
                Thread.sleep(950);
            }
        } catch (IOException | RuntimeException error) {
            if (!closed) listener.receive(this, null, "OBD · Connection lost");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    private ScheduledFuture<?> deadline(BluetoothSocket connection, long timeoutMs) {
        return deadlines.schedule(() -> closeSocket(connection), timeoutMs, TimeUnit.MILLISECONDS);
    }

    private String command(BluetoothSocket connection, InputStream in, OutputStream out,
                           String request, int timeoutMs) throws IOException {
        ScheduledFuture<?> timeout = deadline(connection, timeoutMs);
        try {
            out.write((request + "\r").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            while (data.size() < 4096) {
                int next = in.read();
                if (next == -1) break;
                if (next == '>') return data.toString("US-ASCII");
                data.write(next);
            }
            throw new IOException("Invalid response");
        } finally {
            timeout.cancel(false);
        }
    }

    private Integer value(BluetoothSocket connection, InputStream in, OutputStream out,
                          String pid, int bytes) throws IOException {
        Long reading = decode(command(connection, in, out, "01" + pid, 2500), pid, bytes);
        return reading == null ? null : reading.intValue();
    }

    private static long supportMask(String response, String pid) {
        Long reading = decode(response, pid, 4);
        return reading == null ? -1 : reading;
    }

    static boolean supports(long mask, int offset) {
        return mask >= 0 && offset >= 1 && offset <= 32 && (mask & (1L << (32 - offset))) != 0;
    }

    static Long decode(String response, String pid, int bytes) {
        String prefix = "41" + pid;
        Long reading = null;
        for (String line : response.toUpperCase(Locale.ROOT).split("[\r\n]+")) {
            String compact = line.replace(" ", "").replace("\t", "");
            Matcher matcher = HEX.matcher(compact);
            int end = prefix.length() + bytes * 2;
            if (compact.length() < end || !compact.startsWith(prefix) || !matcher.matches()) continue;
            long value = Long.parseLong(compact.substring(prefix.length(), end), 16);
            if (reading != null && reading != value) return null;
            reading = value;
        }
        return reading;
    }

    private static void closeSocket(BluetoothSocket connection) {
        try {
            connection.close();
        } catch (IOException ignored) {
            // The connection is already gone.
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (socket != null) closeSocket(socket);
        if (worker != null && worker != Thread.currentThread()) worker.interrupt();
        deadlines.shutdownNow();
    }
}

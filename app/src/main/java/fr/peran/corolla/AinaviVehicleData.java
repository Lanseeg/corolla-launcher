package fr.peran.corolla;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;

final class AinaviVehicleData implements ServiceConnection {
    static final String PACKAGE = "com.spd.carinfo";
    private static final String DESCRIPTOR = "com.spd.carinfo.ICarInfoAidlInterface";
    private static final int GET_INT = 9;
    private static final int GET_BUNDLE = 12;
    private static final int RPM = 100042;
    private static final int SPEED = 100043;
    private static final int FUEL_NOW = 100002;
    private static final int RANGE = 100011;
    private static final int OUTSIDE_TEMP = 30023;
    private static final int TYRE_PRESSURE = 70001;
    private static final String[] TYRE_KEYS = {"frontLeft", "frontRight", "rearLeft", "rearRight"};
    private static final int HYBRID_FLOW = 160003;
    private static final int BATTERY_LEVEL = 160006;
    static final String[] FLOW_KEYS = {"wheelMotor", "batteryMotor", "engineWheel", "engineMotor", "motorWheel", "motorBattery"};

    static final class Sample {
        Integer speed, rpm, batteryLevel;
        Double temperature, rangeKm, fuel;
        Double[] tyres;
        boolean tyreWarning;
        String fuelUnit;
        int flow = -1;

        boolean hasReadings() {
            return speed != null || rpm != null || batteryLevel != null || temperature != null
                    || rangeKm != null || fuel != null || flow >= 0 || tyres != null || tyreWarning;
        }
    }

    private final Context context;
    private final Handler ui;
    private final ExecutorService worker;
    private final BiConsumer<Sample, String> listener;
    private final Runnable read = this::scheduleRead;
    private final Runnable timeout = () -> fail("CAN · Connection timed out");
    private IBinder binder;
    private Future<?> pending;
    private boolean bound;
    private boolean speedSeen;
    private boolean rpmSeen;

    AinaviVehicleData(Context context, Handler ui, ExecutorService worker, BiConsumer<Sample, String> listener) {
        this.context = context;
        this.ui = ui;
        this.worker = worker;
        this.listener = listener;
    }

    void start() {
        Intent service = new Intent("com.spd.carinfo.service").setPackage(PACKAGE);
        PackageManager manager = context.getPackageManager();
        ResolveInfo result = manager.resolveService(service, 0);
        if (result == null || result.serviceInfo == null || !PACKAGE.equals(result.serviceInfo.packageName)) {
            fail("CAN · Service unavailable");
            return;
        }
        String permission = result.serviceInfo.permission;
        if (!result.serviceInfo.exported || (permission != null
                && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)) {
            fail("CAN · Access restricted");
            return;
        }
        service.setClassName(PACKAGE, result.serviceInfo.name);
        try {
            bound = context.bindService(service, this, Context.BIND_AUTO_CREATE);
            if (bound) {
                listener.accept(null, "CAN · Connecting…");
                ui.postDelayed(timeout, 5000);
            } else {
                fail("CAN · Service unavailable");
            }
        } catch (SecurityException error) {
            fail("CAN · Access restricted");
        }
    }

    void close() {
        binder = null;
        ui.removeCallbacks(read);
        ui.removeCallbacks(timeout);
        if (pending != null) {
            pending.cancel(true);
            pending = null;
        }
        if (bound) {
            bound = false;
            context.unbindService(this);
        }
    }

    private void fail(String status) {
        close();
        listener.accept(null, status);
    }

    @Override public void onServiceConnected(ComponentName name, IBinder connected) {
        if (!bound) return;
        binder = connected;
        ui.removeCallbacks(timeout);
        scheduleRead();
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        if (bound) fail("CAN · Service disconnected");
    }

    @Override public void onBindingDied(ComponentName name) {
        if (bound) fail("CAN · Service disconnected");
    }

    @Override public void onNullBinding(ComponentName name) {
        if (bound) fail("CAN · Read interface unavailable");
    }

    private void scheduleRead() {
        IBinder service = binder;
        if (service == null) return;
        pending = worker.submit(() -> {
            try {
                if (!DESCRIPTOR.equals(service.getInterfaceDescriptor())) {
                    reportFailure(service, "CAN · Unsupported interface");
                    return;
                }
                Sample sample = readSample(service);
                ui.post(() -> {
                    if (binder != service) return;
                    if (sample.speed != null && sample.speed > 0) speedSeen = true;
                    if (sample.rpm != null && sample.rpm > 0) rpmSeen = true;
                    // Some firmware builds return an unqualified zero for unsupported scalar fields.
                    if (!speedSeen && Integer.valueOf(0).equals(sample.speed)) sample.speed = null;
                    if (!rpmSeen && Integer.valueOf(0).equals(sample.rpm)) sample.rpm = null;
                    listener.accept(sample, sample.hasReadings() ? "Ainavi CAN" : "CAN · No readings");
                    ui.postDelayed(read, 1000);
                });
            } catch (SecurityException error) {
                reportFailure(service, "CAN · Access restricted");
            } catch (RemoteException | RuntimeException error) {
                reportFailure(service, "CAN · Read interface unavailable");
            }
        });
    }

    private void reportFailure(IBinder service, String status) {
        ui.post(() -> { if (binder == service) fail(status); });
    }

    private static Sample readSample(IBinder binder) throws RemoteException {
        Sample sample = new Sample();
        sample.speed = checkedInt(binder, SPEED, 0, 260);
        sample.rpm = checkedInt(binder, RPM, 0, 8500);
        Bundle outside = readBundle(binder, OUTSIDE_TEMP);
        Double temperature = value(outside);
        int tempUnit = unit(outside);
        if (temperature != null && tempUnit >= 0 && tempUnit <= 1) {
            double celsius = tempUnit == 1 ? (temperature - 32) * 5 / 9 : temperature;
            if (celsius >= -60 && celsius <= 65) sample.temperature = celsius;
        }
        Bundle range = readBundle(binder, RANGE);
        Double distance = value(range);
        int rangeUnit = unit(range);
        if (distance != null && distance >= 0 && distance <= 2000 && (rangeUnit == 1 || rangeUnit == 2)) {
            sample.rangeKm = distance * (rangeUnit == 1 ? 1.609344 : 1);
        }
        Bundle fuel = readBundle(binder, FUEL_NOW);
        Double consumption = value(fuel);
        String fuelUnit = fuelUnit(unit(fuel));
        if (consumption != null && consumption >= 0 && consumption <= 300 && fuelUnit != null) {
            sample.fuel = consumption;
            sample.fuelUnit = fuelUnit;
        }
        Bundle flow = readBundle(binder, HYBRID_FLOW);
        sample.flow = flowMask(flow);
        Integer level = checkedInt(binder, BATTERY_LEVEL, 0, 8);
        if (level != null && (level > 0 || sample.flow >= 0)) sample.batteryLevel = level;
        Bundle tyreData = optional(() -> readBundle(binder, TYRE_PRESSURE));
        if (tyreData != null && tyreData.getInt("hasTPMS", 1) != 0) {
            // The Toyota Car settings UI interprets warnState=1 as a vehicle-wide TPMS alert.
            sample.tyreWarning = tyreData.getInt("warnState", -1) == 1;
            Double[] pressures = new Double[TYRE_KEYS.length];
            boolean hasPressure = false;
            for (int i = 0; i < TYRE_KEYS.length; i++) {
                pressures[i] = pressureInBar(number(tyreData, TYRE_KEYS[i]), unit(tyreData));
                hasPressure |= pressures[i] != null;
            }
            if (hasPressure) sample.tyres = pressures;
        }
        return sample;
    }

    private interface OptionalReading<T> {
        T read() throws RemoteException;
    }

    private static <T> T optional(OptionalReading<T> reader) throws RemoteException {
        try {
            return reader.read();
        } catch (IllegalArgumentException | UnsupportedOperationException | SecurityException error) {
            return null;
        }
    }

    static Double pressureInBar(Double reading, int unit) {
        if (reading == null || unit < 0 || unit > 2) return null;
        double bar = reading * (unit == 0 ? 1 : unit == 1 ? 0.0689475729 : 0.01);
        return bar > 0 && bar <= 8 ? bar : null;
    }

    static int flowMask(Bundle flow) {
        if (flow == null) return -1;
        int bits = 0;
        boolean present = false;
        for (int i = 0; i < FLOW_KEYS.length; i++) {
            String key = FLOW_KEYS[i];
            if (!flow.containsKey(key)) continue;
            int value = flow.getInt(key, -1);
            if (value != 0 && value != 1) continue;
            present = true;
            bits |= value << i;
        }
        return present ? bits : -1;
    }

    static String fuelUnit(int unit) {
        switch (unit) {
            case 0: return "mpg US";
            case 1: return "km/L";
            case 2: return "L/100 km";
            case 3: return "mpg UK";
            default: return null;
        }
    }

    private static int unit(Bundle bundle) {
        return bundle == null ? -1 : bundle.getInt("unit", -1);
    }

    private static Double value(Bundle bundle) {
        return number(bundle, "value");
    }

    @SuppressWarnings("deprecation")
    private static Double number(Bundle bundle, String key) {
        Object raw = bundle == null ? null : bundle.get(key);
        if (!(raw instanceof Number)) return null;
        double number = ((Number) raw).doubleValue();
        return Double.isFinite(number) ? number : null;
    }

    private static Integer checkedInt(IBinder binder, int property, int min, int max) throws RemoteException {
        return query(binder, GET_INT, property, reply -> {
            if (reply.dataAvail() < 4) return null;
            int number = reply.readInt();
            return number >= min && number <= max ? number : null;
        });
    }

    private static Bundle readBundle(IBinder binder, int property) throws RemoteException {
        return query(binder, GET_BUNDLE, property, reply ->
                reply.dataAvail() < 4 || reply.readInt() == 0 ? null : Bundle.CREATOR.createFromParcel(reply));
    }

    private interface ReplyReader<T> {
        T read(Parcel reply);
    }

    private static <T> T query(IBinder binder, int operation, int property, ReplyReader<T> reader) throws RemoteException {
        Parcel request = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            request.writeInterfaceToken(DESCRIPTOR);
            request.writeInt(property);
            request.writeInt(0);
            if (!binder.transact(operation, request, reply, 0) || reply.dataSize() < 4) return null;
            reply.readException();
            return reader.read(reply);
        } finally {
            reply.recycle();
            request.recycle();
        }
    }
}

package fr.peran.corolla;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String DASHBOARD = "file:///android_asset/dashboard.html";
    private static final int REQUEST_EXPORT_STORAGE = 6;
    private static final int REQUEST_BLUETOOTH = 2;
    private static final int REQUEST_LOCATION = 3;
    private static final int REQUEST_OVERLAY = 4;
    private static final int REQUEST_NOTIFICATIONS = 5;

    private final Handler ui = new Handler(android.os.Looper.getMainLooper());
    private DashboardLogo dashboardLogo;
    private final TripMeter trip = new TripMeter();
    private final ExecutorService canWorker = Executors.newSingleThreadExecutor();
    private AinaviVehicleData canReader;
    private AinaviVehicleData.Sample canSample;
    private String canStatus;
    private long canAt;
    private WebView web;
    private SharedPreferences prefs;
    private LocationManager locationManager;
    private String pendingDiagnosticsPackage;
    private boolean ready;
    private boolean resumed;
    private long windowHiddenAt;
    private long entranceAt = -1000;
    private boolean gpsActive;
    private Double gpsSpeed;
    private long gpsAt;
    private ObdReader obd;
    private ObdReader.Sample sample;
    private long sampleAt;
    private String obdStatus;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            if (resumed) ui.postDelayed(this, 1000);
        }
    };
    private final LocationListener locationListener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            gpsAt = location.getElapsedRealtimeNanos() / 1000000;
            gpsSpeed = location.hasSpeed() && location.getSpeed() >= 0
                    ? (double) location.getSpeed() * 3.6 : null;
            render();
        }
        @Override public void onProviderDisabled(String provider) {
            gpsSpeed = null;
            render();
        }
        @Override public void onProviderEnabled(String provider) {}
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        if (state != null) pendingDiagnosticsPackage = state.getString("pendingDiagnosticsPackage");
        locationManager = getSystemService(LocationManager.class);
        dashboardLogo = new DashboardLogo(this,
                (name, value) -> sendToDashboard("importLauncherPng", JSONObject.quote(name) + "," + JSONObject.quote(value)),
                skipped -> sendToDashboard("finishLauncherPngImport", Integer.toString(skipped)),
                value -> sendToDashboard("restoreLegacyLauncherLogo", JSONObject.quote(value)));
        web = new WebView(this);
        web.setBackgroundColor(0xff000000);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setBlockNetworkLoads(true);
        web.addJavascriptInterface(new DashboardActions(), "Corolla");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !DASHBOARD.equals(request.getUrl().toString());
            }
            @Override public void onPageFinished(WebView view, String url) {
                ready = DASHBOARD.equals(url);
                if (ready) dashboardLogo.load();
                render();
            }
        });
        setContentView(web);
        web.loadUrl(DASHBOARD);
    }

    private void sendToDashboard(String function, String arguments) {
        if (ready && !isDestroyed()) web.evaluateJavascript("window." + function + "(" + arguments + ")", null);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        web.onResume();
        replayEntrance();
        startGps();
        startObd();
        canReader = new AinaviVehicleData(this, ui, canWorker, (reading, status) -> {
            canSample = reading;
            canAt = SystemClock.elapsedRealtime();
            canStatus = status;
            render();
        });
        canReader.start();
        if (prefs.getBoolean("dot", false) && Settings.canDrawOverlays(this)) startDot();
        ui.post(refresh);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            windowHiddenAt = SystemClock.elapsedRealtime();
        } else if (windowHiddenAt != 0 && SystemClock.elapsedRealtime() - windowHiddenAt >= 250) {
            windowHiddenAt = 0;
            replayEntrance();
        }
    }

    private void replayEntrance() {
        long now = SystemClock.elapsedRealtime();
        if (!ready || !resumed || now - entranceAt < 650) return;
        entranceAt = now;
        web.evaluateJavascript("window.animateLauncherShortcuts && window.animateLauncherShortcuts()", null);
    }

    @Override protected void onPause() {
        resumed = false;
        ui.removeCallbacks(refresh);
        stopObd();
        stopGps();
        canReader.close();
        canReader = null;
        canSample = null;
        canStatus = null;
        web.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        canWorker.shutdownNow();
        web.removeJavascriptInterface("Corolla");
        web.destroy();
        super.onDestroy();
    }

    private final class DashboardActions {
        @JavascriptInterface public String getUiState() {
            return prefs.getString("dashboardUi", "{}");
        }

        @JavascriptInterface public void saveUiState(String state) {
            if (state == null || state.length() > 1024) return;
            try {
                JSONObject parsed = new JSONObject(state);
                prefs.edit().putString("dashboardUi", parsed.toString()).apply();
            } catch (JSONException ignored) {
                // Invalid UI state cannot replace the last valid settings.
            }
        }

        @JavascriptInterface public void perform(String action) {
            runOnUiThread(() -> {
                if (!resumed) return;
                switch (action) {
                    case "settings": launchSystemSettings(); break;
                    case "options": showSettings(); break;
                    case "pickPng": dashboardLogo.pick(); break;
                    case "diagnostics": exportAinaviDiagnostics(); break;
                    case "store": launchPlayStore(); break;
                    case "zlink": launchZLink(); break;
                    case "apps":
                        new AppFavorites(MainActivity.this, prefs, apps(), app -> launch(app.activityInfo.packageName,
                                app.activityInfo.name)).show();
                        break;
                    case "phone": launchNamed("phone", "Bluetooth phone", null); break;
                    case "radio": launchRadio(); break;
                    default: break;
                }
            });
        }
    }

    private void showSettings() {
        String[] items = {
                "Ainavi vehicle data diagnostics",
                prefs.getBoolean("dot", false) ? "Disable Home dot" : "Enable Home dot",
                "Select or disconnect OBD adapter",
                prefs.getBoolean("gps", false) ? "Disable GPS speed" : "Enable GPS speed fallback",
                "Reset session average",
                "Choose Android Auto app",
                "Choose Bluetooth phone app",
                "Choose Radio app",
                "Choose Android Home app",
                "Ainavi live connection",
                "Tyre pressure alert thresholds"
        };
        new AlertDialog.Builder(this).setTitle("Launcher options").setItems(items, (dialog, index) -> {
            switch (index) {
                case 0: showAinaviDiagnostics(); break;
                case 1: toggleDot(); break;
                case 2: chooseObd(); break;
                case 3: toggleGps(); break;
                case 4: trip.reset(); render(); break;
                case 5: showApps("Choose Android Auto app", "zlink"); break;
                case 6: showApps("Choose Bluetooth phone app", "phone"); break;
                case 7: showApps("Choose Radio app", "radio"); break;
                case 8: open(new Intent(Settings.ACTION_HOME_SETTINGS)); break;
                case 9:
                    new AlertDialog.Builder(this).setTitle("Ainavi live connection")
                            .setMessage(canStatus == null ? "CAN · No readings" : canStatus)
                            .setNeutralButton("Export service ZIP", (d, w) -> saveDiagnostics(AinaviVehicleData.PACKAGE))
                            .setPositiveButton("Close", null).show();
                    break;
                case 10: showTyreThresholds(); break;
                default: break;
            }
        }).setNegativeButton("Close", null).show();
    }

    private void showTyreThresholds() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(24 * getResources().getDisplayMetrics().density);
        form.setPadding(inset, 0, inset, 0);
        EditText front = thresholdInput("Front threshold (bar)", "frontTyreThreshold");
        EditText rear = thresholdInput("Rear threshold (bar)", "rearTyreThreshold");
        form.addView(front);
        form.addView(rear);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Tyre pressure alert thresholds")
                .setMessage("Each bar turns red below the limit for its axle. Leave a field empty to disable that limit.")
                .setView(form).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                double frontLimit = parseTyreThreshold(front.getText().toString());
                double rearLimit = parseTyreThreshold(rear.getText().toString());
                prefs.edit().putFloat("frontTyreThreshold", (float) frontLimit)
                        .putFloat("rearTyreThreshold", (float) rearLimit).apply();
                dialog.dismiss();
                render();
            } catch (IllegalArgumentException error) {
                toast("Enter a pressure in bar, or leave the field empty.");
            }
        });
    }

    private EditText thresholdInput(String hint, String key) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        float saved = prefs.getFloat(key, 0);
        if (saved > 0) input.setText(Float.toString(saved));
        return input;
    }

    static double parseTyreThreshold(String value) {
        String cleaned = value.trim().replace(',', '.');
        if (cleaned.isEmpty()) return 0;
        double pressure = Double.parseDouble(cleaned);
        if (!Double.isFinite(pressure) || pressure <= 0 || pressure > 8) throw new IllegalArgumentException("Invalid pressure");
        return pressure;
    }

    private void showAinaviDiagnostics() {
        ResolveInfo car = findCarSettings();
        if (car == null) {
            chooseDiagnosticsApp();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Ainavi vehicle data")
                .setMessage(car.loadLabel(getPackageManager()) + "\n" + car.activityInfo.packageName
                        + "\n\nExport the app package and component list directly to Downloads.")
                .setNeutralButton("Choose app", (d, w) -> chooseDiagnosticsApp())
                .setPositiveButton("Save ZIP to Downloads", (d, w) -> saveDiagnostics(car))
                .setNegativeButton("Close", null).show();
    }

    private void exportAinaviDiagnostics() {
        ResolveInfo car = findCarSettings();
        if (car == null) chooseDiagnosticsApp();
        else saveDiagnostics(car);
    }

    private void chooseDiagnosticsApp() {
        List<ResolveInfo> installed = apps();
        if (installed.isEmpty()) {
            toast("No launchable apps found.");
            return;
        }
        AppGrid.show(this, "Select Car settings for diagnostics", installed, this::saveDiagnostics);
    }

    private void saveDiagnostics(ResolveInfo app) {
        saveDiagnostics(app.activityInfo.packageName);
    }

    private void saveDiagnostics(String packageName) {
        if (Build.VERSION.SDK_INT <= 28 && !has(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            pendingDiagnosticsPackage = packageName;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_EXPORT_STORAGE);
        } else {
            AinaviDiagnostics.saveToDownloads(this, packageName);
        }
    }

    private ResolveInfo findCarSettings() {
        return namedApp(apps(), "Car settings");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pendingDiagnosticsPackage", pendingDiagnosticsPackage);
    }

    private void launchPlayStore() {
        Intent store = getPackageManager().getLaunchIntentForPackage("com.android.vending");
        if (store == null) toast("Google Play Store is unavailable on this unit.");
        else open(store);
    }

    private List<ResolveInfo> apps() {
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager manager = getPackageManager();
        List<ResolveInfo> result = new ArrayList<>(manager.queryIntentActivities(launcher, 0));
        result.removeIf(app -> app.activityInfo.packageName.equals(getPackageName()));
        result.sort(Comparator.comparing(app -> app.loadLabel(manager).toString().toLowerCase(Locale.ROOT)));
        return result;
    }

    private void showApps(String title, String shortcut) {
        List<ResolveInfo> installed = apps();
        if (installed.isEmpty()) {
            toast("No apps found.");
            return;
        }
        AppGrid.show(this, title, installed, app -> {
            String pkg = app.activityInfo.packageName;
            String cls = app.activityInfo.name;
            if (shortcut == null) {
                launch(pkg, cls);
            } else {
                prefs.edit().putString(shortcut + "Package", pkg).putString(shortcut + "Activity", cls).apply();
                toast("Shortcut saved.");
                launch(pkg, cls);
            }
        });
    }

    private ResolveInfo namedApp(List<ResolveInfo> installed, String label) {
        for (ResolveInfo app : installed) {
            String name = app.loadLabel(getPackageManager()).toString().trim().replaceAll("\\s+", " ");
            if (label.equalsIgnoreCase(name)) return app;
            CharSequence applicationName = app.activityInfo.applicationInfo.loadLabel(getPackageManager());
            if (label.equalsIgnoreCase(applicationName.toString().trim())) return app;
        }
        return null;
    }

    private void launchNamed(String shortcut, String name, Intent fallback) {
        String saved = prefs.getString(shortcut + "Package", "");
        String activity = prefs.getString(shortcut + "Activity", "");
        if (!saved.isEmpty() && launch(saved, activity)) return;
        ResolveInfo app = namedApp(apps(), name);
        if (app != null && launch(app.activityInfo.packageName, app.activityInfo.name)) return;
        if (fallback == null || !open(fallback)) showApps("Choose " + name, shortcut);
    }

    private void launchSystemSettings() {
        ResolveInfo settings = namedApp(apps(), "System Settings");
        if (settings != null && launch(settings.activityInfo.packageName, settings.activityInfo.name)) return;
        open(new Intent(Settings.ACTION_SETTINGS));
    }

    private void launchZLink() {
        String saved = prefs.getString("zlinkPackage", "");
        String activity = prefs.getString("zlinkActivity", "");
        if (!saved.isEmpty() && launch(saved, activity)) return;
        List<ResolveInfo> candidates = new ArrayList<>();
        for (ResolveInfo app : apps()) {
            String name = app.loadLabel(getPackageManager()).toString().toLowerCase(Locale.ROOT);
            String pkg = app.activityInfo.packageName.toLowerCase(Locale.ROOT);
            if (name.contains("zlink") || name.contains("tlink") || pkg.contains("zlink") || pkg.contains("tlink")) {
                candidates.add(app);
            }
        }
        if (candidates.size() == 1) {
            ResolveInfo choice = candidates.get(0);
            if (launch(choice.activityInfo.packageName, choice.activityInfo.name)) return;
        }
        showApps("Choose Android Auto app", "zlink");
    }

    private void launchRadio() {
        String saved = prefs.getString("radioPackage", "");
        String activity = prefs.getString("radioActivity", "");
        if (!saved.isEmpty() && launch(saved, activity)) return;
        for (ResolveInfo app : apps()) {
            String name = app.loadLabel(getPackageManager()).toString().trim().toLowerCase(Locale.ROOT);
            if ((name.equals("radio") || name.equals("fm radio")) && launch(app.activityInfo.packageName, app.activityInfo.name)) return;
        }
        showApps("Choose Radio app", "radio");
    }

    private boolean launch(String pkg, String cls) {
        return open(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private boolean open(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            toast("This action is unavailable on this unit.");
            return false;
        }
    }

    private void toggleDot() {
        if (prefs.getBoolean("dot", false)) {
            prefs.edit().putBoolean("dot", false).apply();
            stopService(new Intent(this, HomeDotService.class));
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Intent permission = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivityForResult(permission, REQUEST_OVERLAY);
            } catch (android.content.ActivityNotFoundException | SecurityException error) {
                toast("Overlay permission is unavailable on this unit.");
            }
        } else {
            enableDot();
        }
    }

    private void enableDot() {
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)
                && !prefs.getBoolean("askedDotNotifications", false)) {
            prefs.edit().putBoolean("askedDotNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        prefs.edit().putBoolean("dot", true).apply();
        startDot();
    }

    private void startDot() {
        try {
            startForegroundService(new Intent(this, HomeDotService.class));
        } catch (IllegalStateException | SecurityException error) {
            toast("The Home dot is unavailable on this unit.");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OVERLAY && Settings.canDrawOverlays(this)) enableDot();
        if (DashboardLogo.REQUEST_PNG == requestCode && resultCode == RESULT_OK && data != null) {
            dashboardLogo.open(data);
        }
    }

    private boolean has(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST_EXPORT_STORAGE) {
            String packageName = pendingDiagnosticsPackage;
            pendingDiagnosticsPackage = null;
            if (packageName != null && has(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                AinaviDiagnostics.saveToDownloads(this, packageName);
            } else {
                toast("Allow storage access to save the ZIP in Downloads.");
            }
        }
        if (code == DashboardLogo.REQUEST_STORAGE && has(Manifest.permission.READ_EXTERNAL_STORAGE)) dashboardLogo.fromDownloads();
        if (code == REQUEST_NOTIFICATIONS) enableDot();
        if (code == REQUEST_BLUETOOTH && has(Manifest.permission.BLUETOOTH_CONNECT)) chooseObd();
        if (code == REQUEST_LOCATION && has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            prefs.edit().putBoolean("gps", true).apply();
            startGps();
            render();
        }
    }

    private void toggleGps() {
        if (prefs.getBoolean("gps", false)) {
            prefs.edit().putBoolean("gps", false).apply();
            stopGps();
            render();
        } else if (has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            prefs.edit().putBoolean("gps", true).apply();
            startGps();
            render();
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION);
        }
    }

    private void startGps() {
        if (gpsActive || !prefs.getBoolean("gps", false) || !has(Manifest.permission.ACCESS_FINE_LOCATION)) return;
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, locationListener);
            gpsActive = true;
        } catch (IllegalArgumentException | SecurityException error) {
            toast("GPS unavailable.");
        }
    }

    private void stopGps() {
        if (gpsActive) locationManager.removeUpdates(locationListener);
        gpsActive = false;
        gpsSpeed = null;
    }

    private BluetoothAdapter bluetooth() {
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    private boolean bluetoothAllowed() {
        return Build.VERSION.SDK_INT < 31 || has(Manifest.permission.BLUETOOTH_CONNECT);
    }

    private void chooseObd() {
        if (!bluetoothAllowed()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH);
            return;
        }
        BluetoothAdapter adapter = bluetooth();
        if (adapter == null || !adapter.isEnabled()) {
            toast("Bluetooth unavailable or turned off.");
            return;
        }
        List<BluetoothDevice> paired = new ArrayList<>(adapter.getBondedDevices());
        paired.sort(Comparator.comparing(BluetoothDevice::getAddress));
        String[] items = new String[paired.size() + 2];
        items[0] = "Disconnect";
        items[1] = "Open Bluetooth settings to pair";
        for (int i = 0; i < paired.size(); i++) {
            BluetoothDevice device = paired.get(i);
            String name = device.getName();
            items[i + 2] = (name == null ? "Bluetooth device" : name) + "\n" + device.getAddress();
        }
        new AlertDialog.Builder(this).setTitle("Classic Bluetooth OBD adapter")
                .setItems(items, (dialog, index) -> {
                    if (index == 1) {
                        open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                        return;
                    }
                    String address = index == 0 ? "" : paired.get(index - 2).getAddress();
                    if (!address.equals(prefs.getString("obd", ""))) trip.reset();
                    prefs.edit().putString("obd", address).apply();
                    stopObd();
                    startObd();
                    render();
                }).setNegativeButton("Close", null).show();
    }

    private void startObd() {
        if (!resumed || obd != null) return;
        String address = prefs.getString("obd", "");
        if (address.isEmpty()) return;
        if (!bluetoothAllowed()) {
            obdStatus = "OBD · Bluetooth permission required";
            return;
        }
        BluetoothAdapter adapter = bluetooth();
        if (adapter == null || !adapter.isEnabled()) {
            obdStatus = "OBD · Bluetooth unavailable";
            return;
        }
        try {
            BluetoothDevice device = adapter.getRemoteDevice(address);
            if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
                obdStatus = "OBD · Pair the adapter first";
                return;
            }
            obdStatus = "OBD · Connecting…";
            obd = new ObdReader(device, (reader, value, status) -> ui.post(() -> {
                if (!resumed || obd != reader) return;
                sample = value;
                obdStatus = status;
                sampleAt = SystemClock.elapsedRealtime();
                if (value != null) trip.add(value.speed, value.fuelRate, sampleAt);
                else trip.interrupt();
                render();
            }));
            obd.start();
        } catch (IllegalArgumentException | SecurityException error) {
            obdStatus = "OBD · Connection unavailable";
        }
    }

    private void stopObd() {
        if (obd != null) {
            obd.close();
            obd = null;
        }
        sample = null;
        obdStatus = null;
        trip.interrupt();
    }

    private void render() {
        if (!ready) return;
        long now = SystemClock.elapsedRealtime();
        ObdReader.Sample current = sample != null && now - sampleAt <= 4500 ? sample : null;
        AinaviVehicleData.Sample can = canSample != null && now - canAt <= 3500 && canSample.hasReadings()
                ? canSample : null;
        boolean gpsFresh = gpsSpeed != null && now - gpsAt <= 3500;
        Integer obdSpeed = current == null ? null : current.speed;
        Integer canSpeed = can == null ? null : can.speed;
        Integer vehicleSpeed = canSpeed == null ? obdSpeed : canSpeed;
        Double speed = vehicleSpeed == null ? (gpsFresh ? gpsSpeed : null) : Double.valueOf(vehicleSpeed);
        String status = canStatus == null ? "No vehicle data" : canStatus;
        if (can == null && current != null) status = obdStatus;
        if (vehicleSpeed == null && gpsFresh) status = can != null ? "Ainavi CAN · GPS speed" : "GPS speed";
        if (can == null && current == null && !gpsFresh && gpsActive) status = "GPS · Acquiring signal";
        if (can == null && "Ainavi CAN".equals(status)) status = "CAN · Readings expired";
        try {
            JSONObject data = new JSONObject().put("status", status).put("speed", speed);
            if (gpsFresh) data.put("wheelSpeed", gpsSpeed);
            Number rpm = current == null ? null : current.rpm;
            Number temperature = current == null ? null : current.temperature;
            if (can != null) {
                if (can.rpm != null) rpm = can.rpm;
                if (can.temperature != null) temperature = can.temperature;
                data.put("batteryLevel", can.batteryLevel).put("range", can.rangeKm);
                if (can.rangeKm != null) data.put("rangeSample", canAt);
                data.put("tyreWarning", can.tyreWarning);
                if (can.tyres != null) {
                    JSONArray tyres = new JSONArray();
                    JSONArray tyreLow = new JSONArray();
                    float frontLimit = prefs.getFloat("frontTyreThreshold", 0);
                    float rearLimit = prefs.getFloat("rearTyreThreshold", 0);
                    for (int i = 0; i < can.tyres.length; i++) {
                        Double pressure = can.tyres[i];
                        float threshold = i < 2 ? frontLimit : rearLimit;
                        tyres.put(pressure == null ? JSONObject.NULL : pressure);
                        tyreLow.put(pressure != null && threshold > 0
                                && Math.round(pressure * 100) < Math.round(threshold * 100));
                    }
                    data.put("tyres", tyres).put("tyreLow", tyreLow);
                }
                if (can.flow >= 0) data.put("hybridMask", can.flow);
            }
            data.put("rpm", rpm).put("temperature", temperature);
            if (can != null && can.fuel != null) {
                data.put("instant", can.fuel).put("instantUnit", can.fuelUnit);
            } else if (current != null && current.fuelRate != null) {
                boolean moving = obdSpeed != null && obdSpeed > 0;
                data.put("instant", moving ? 100 * current.fuelRate / obdSpeed : current.fuelRate);
                data.put("instantUnit", moving ? "L/100 km" : "L/h");
            }
            data.put("average", trip.average());
            web.evaluateJavascript("window.renderVehicle && window.renderVehicle(" + data + ")", null);
        } catch (JSONException error) {
            android.util.Log.w("Corolla", "Invalid vehicle measurement", error);
        }
    }

    void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}

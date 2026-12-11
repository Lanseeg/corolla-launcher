package fr.peran.corolla;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class AinaviDiagnostics {
    private AinaviDiagnostics() {}

    static void saveToDownloads(MainActivity owner, String packageName) {
        new Thread(() -> {
            boolean canService = AinaviVehicleData.PACKAGE.equals(packageName);
            String kind = canService ? "CanService" : "CarSettings";
            String name = "Ainavi-" + kind + "-Diagnostics-" + UUID.randomUUID().toString().substring(0, 8) + ".zip";
            try {
                PackageInfo info = owner.getPackageManager().getPackageInfo(packageName,
                        PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                                | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS
                                | PackageManager.GET_PERMISSIONS);
                boolean included = Build.VERSION.SDK_INT >= 29
                        ? saveUsingMediaStore(owner.getContentResolver(), name, info)
                        : saveLegacy(name, info);
                owner.runOnUiThread(() -> showSaved(owner, name, included));
            } catch (PackageManager.NameNotFoundException | IOException | RuntimeException error) {
                Log.w("Corolla", "Diagnostics export failed", error);
                owner.runOnUiThread(() -> owner.toast("Could not save diagnostics in Downloads."));
            }
        }, "Ainavi-diagnostics").start();
    }

    private static boolean saveUsingMediaStore(ContentResolver resolver, String name,
                                                PackageInfo info) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/");
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
        if (uri == null) throw new IOException("Downloads entry unavailable");

        boolean published = false;
        try {
            boolean included;
            try (OutputStream output = resolver.openOutputStream(uri, "w")) {
                if (output == null) throw new IOException("Downloads entry could not be opened");
                included = writeArchive(output, info);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(uri, ready, null, null) != 1) throw new IOException("Could not publish ZIP");
            published = true;
            return included;
        } finally {
            if (!published) resolver.delete(uri, null, null);
        }
    }

    private static boolean saveLegacy(String name, PackageInfo info) throws IOException {
        File folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IOException("Downloads folder unavailable");
        }
        File partial = File.createTempFile(".ainavi-", ".tmp", folder);
        try {
            boolean included;
            try (OutputStream output = new FileOutputStream(partial)) {
                included = writeArchive(output, info);
            }
            if (!partial.renameTo(new File(folder, name))) throw new IOException("Could not publish ZIP");
            return included;
        } finally {
            if (partial.exists() && !partial.delete()) Log.w("Corolla", "Could not remove partial diagnostics file");
        }
    }

    private static boolean writeArchive(OutputStream output, PackageInfo info) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            String label = AinaviVehicleData.PACKAGE.equals(info.packageName) ? "can-service" : "car-settings";
            boolean included = copyApk(zip, info.applicationInfo.sourceDir, label + "-base.apk");
            String[] splits = info.applicationInfo.splitSourceDirs;
            if (included && splits != null) {
                for (int i = 0; i < splits.length; i++) {
                    copyApk(zip, splits[i], label + "-split-" + (i + 1) + ".apk");
                }
            }
            zip.putNextEntry(new ZipEntry("components.txt"));
            zip.write(report(info, included).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            return included;
        }
    }

    private static boolean copyApk(ZipOutputStream zip, String path, String entry) throws IOException {
        FileInputStream source;
        try {
            source = new FileInputStream(path);
        } catch (FileNotFoundException | SecurityException error) {
            return false;
        }
        try (FileInputStream input = source) {
            zip.putNextEntry(new ZipEntry(entry));
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1) zip.write(buffer, 0, count);
            zip.closeEntry();
            return true;
        }
    }

    private static void showSaved(MainActivity owner, String name, boolean included) {
        if (owner.isFinishing() || owner.isDestroyed()) return;
        String note = included ? "App package and component report included." : "Component report included. Android did not expose the APK.";
        new AlertDialog.Builder(owner).setTitle("Diagnostics saved")
                .setMessage("Internal storage → Downloads\n\n" + name + "\n\n" + note)
                .setPositiveButton("Close", null).show();
    }

    private static String report(PackageInfo info, boolean included) {
        StringBuilder text = new StringBuilder("Ainavi app diagnostics\n")
                .append("Package: ").append(info.packageName)
                .append("\nVersion: ").append(info.versionName)
                .append("\nAndroid API: ").append(Build.VERSION.SDK_INT)
                .append("\nBuild: ").append(Build.DISPLAY)
                .append("\nAPK included: ").append(included).append("\n");
        addActivities(text, info.activities, "Activity");
        addActivities(text, info.receivers, "Receiver");
        if (info.services != null) {
            for (ServiceInfo service : info.services) {
                text.append("Service ").append(service.name).append(" exported=").append(service.exported)
                        .append(" permission=").append(service.permission).append('\n');
            }
        }
        if (info.providers != null) {
            for (ProviderInfo provider : info.providers) {
                text.append("Provider ").append(provider.name).append(" exported=").append(provider.exported)
                        .append(" authority=").append(provider.authority)
                        .append(" readPermission=").append(provider.readPermission).append('\n');
            }
        }
        if (info.requestedPermissions != null) {
            for (String permission : info.requestedPermissions) text.append("Requested ").append(permission).append('\n');
        }
        return text.toString();
    }

    private static void addActivities(StringBuilder text, ActivityInfo[] items, String kind) {
        if (items == null) return;
        for (ActivityInfo item : items) {
            text.append(kind).append(' ').append(item.name).append(" exported=").append(item.exported)
                    .append(" permission=").append(item.permission).append('\n');
        }
    }
}

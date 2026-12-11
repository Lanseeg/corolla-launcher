package fr.peran.corolla;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.database.Cursor;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.util.AtomicFile;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class DashboardLogo {
    static final int REQUEST_PNG = 7;
    static final int REQUEST_STORAGE = 8;
    private static final int INPUT_LIMIT = 8 * 1024 * 1024;
    private static final int LOGO_EDGE = 256;
    private static final byte[] PNG_HEADER = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};

    private final MainActivity owner;
    private final AtomicFile logo;
    private final BiConsumer<String, String> imported;
    private final Consumer<Integer> finished;
    private final Consumer<String> legacy;
    private boolean importing;

    DashboardLogo(MainActivity owner, BiConsumer<String, String> imported, Consumer<Integer> finished,
                  Consumer<String> legacy) {
        this.owner = owner;
        this.imported = imported;
        this.finished = finished;
        this.legacy = legacy;
        logo = new AtomicFile(new File(owner.getFilesDir(), "dashboard-logo.png"));
    }

    void load() {
        try {
            legacy.accept(dataUri(logo.readFully()));
        } catch (FileNotFoundException ignored) {
            // The dashboard already shows its default logo.
        } catch (IOException error) {
            owner.toast("Could not load the saved PNG logo.");
        }
    }

    void pick() {
        if (importing) return;
        if (launchPicker(Intent.ACTION_OPEN_DOCUMENT) || launchPicker(Intent.ACTION_GET_CONTENT)) return;
        if (Build.VERSION.SDK_INT <= 28) fromDownloads();
        else owner.toast("No Android file picker is available.");
    }

    private boolean launchPicker(String action) {
        Intent picker = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("image/png")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            owner.startActivityForResult(picker, REQUEST_PNG);
            return true;
        } catch (ActivityNotFoundException | SecurityException error) {
            return false;
        }
    }

    void fromDownloads() {
        if (Build.VERSION.SDK_INT > 28) return;
        if (owner.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            owner.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST_STORAGE);
            return;
        }
        File folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File[] files = folder.listFiles(file -> file.isFile()
                && file.getName().toLowerCase(Locale.ROOT).endsWith(".png"));
        if (files == null || files.length == 0) {
            owner.toast("Copy a PNG into Internal storage → Downloads, then try again.");
            return;
        }
        Arrays.sort(files, (left, right) -> left.getName().compareToIgnoreCase(right.getName()));
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = files[i].getName();
        new AlertDialog.Builder(owner).setTitle("Choose PNG from Downloads")
                .setItems(names, (dialog, index) -> importFiles(Collections.singletonList(Uri.fromFile(files[index]))))
                .setNegativeButton("Close", null).show();
    }

    void open(Intent intent) {
        List<Uri> uris = new ArrayList<>();
        ClipData selection = intent.getClipData();
        if (selection != null) {
            for (int i = 0; i < selection.getItemCount(); i++) {
                Uri uri = selection.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        } else if (intent.getData() != null) uris.add(intent.getData());
        importFiles(uris);
    }

    private void importFiles(List<Uri> uris) {
        if (uris.isEmpty() || importing) return;
        importing = true;
        new Thread(() -> {
            int skipped = 0;
            for (Uri uri : uris) {
                try {
                    byte[] image = resizePng(read(uri));
                    String name = fileName(uri);
                    String value = dataUri(image);
                    owner.runOnUiThread(() -> imported.accept(name, value));
                } catch (IOException | RuntimeException error) {
                    skipped++;
                }
            }
            int failures = skipped;
            owner.runOnUiThread(() -> {
                importing = false;
                finished.accept(failures);
            });
        }, "Corolla-logo").start();
    }

    private String fileName(Uri uri) {
        String name = uri.getLastPathSegment();
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = owner.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
            } catch (RuntimeException ignored) {
                // Some pickers do not provide a display name.
            }
        }
        if (name == null || name.isEmpty()) return "PNG";
        if (name.toLowerCase(Locale.ROOT).endsWith(".png")) name = name.substring(0, name.length() - 4);
        return name.isEmpty() ? "PNG" : name.substring(0, Math.min(120, name.length()));
    }

    private static String dataUri(byte[] image) {
        return "data:image/png;base64," + Base64.encodeToString(image, Base64.NO_WRAP);
    }

    private byte[] read(Uri uri) throws IOException {
        try (InputStream input = owner.getContentResolver().openInputStream(uri);
                ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            if (input == null) throw new IOException("No image data");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (data.size() + count > INPUT_LIMIT) throw new IOException("PNG too large");
                data.write(buffer, 0, count);
            }
            return data.toByteArray();
        }
    }

    private static byte[] resizePng(byte[] data) throws IOException {
        if (!Arrays.equals(PNG_HEADER, Arrays.copyOf(data, PNG_HEADER.length))) throw new IOException("Invalid PNG");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        int maxEdge = Math.max(options.outWidth, options.outHeight);
        if (maxEdge < 1 || maxEdge > 16000) throw new IOException("Invalid dimensions");
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (maxEdge / options.inSampleSize > LOGO_EDGE * 2) options.inSampleSize *= 2;
        Bitmap original = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        if (original == null) throw new IOException("Invalid bitmap");
        float scale = Math.min(1f, LOGO_EDGE / (float) Math.max(original.getWidth(), original.getHeight()));
        Bitmap image = Bitmap.createScaledBitmap(original, Math.max(1, Math.round(original.getWidth() * scale)),
                Math.max(1, Math.round(original.getHeight() * scale)), true);
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("Encoding failed");
            return output.toByteArray();
        } finally {
            if (image != original) image.recycle();
            original.recycle();
        }
    }
}

package fr.peran.corolla;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

final class AppFavorites {
    private static final int SLOT_COUNT = 5;
    private static final List<String> SUGGESTIONS = Arrays.asList(
            "car settings", "maps", "music", "file manager", "chrome");

    private final MainActivity owner;
    private final SharedPreferences prefs;
    private final List<ResolveInfo> installed;
    private final Map<String, ResolveInfo> byComponent = new HashMap<>();
    private final Consumer<ResolveInfo> launch;

    AppFavorites(MainActivity owner, SharedPreferences prefs, List<ResolveInfo> installed,
                 Consumer<ResolveInfo> launch) {
        this.owner = owner;
        this.prefs = prefs;
        this.installed = new ArrayList<>(installed);
        this.launch = launch;
        for (ResolveInfo app : installed) byComponent.put(key(app), app);
    }

    void show() {
        seedFavorites();
        GridLayout grid = new GridLayout(owner);
        int columns = owner.getResources().getDisplayMetrics().widthPixels >= px(620) ? 6 : 3;
        grid.setColumnCount(columns);
        grid.setPadding(px(12), px(6), px(12), px(8));
        AlertDialog dialog = new AlertDialog.Builder(owner).setTitle("Favorite apps")
                .setView(grid).setNegativeButton("Close", null).create();
        for (int i = 0; i < SLOT_COUNT; i++) {
            int slot = i;
            ResolveInfo app = favorite(slot);
            String empty = "Add favorite";
            LinearLayout tile = makeTile(app == null ? empty : label(app), app);
            grid.addView(tile, params(i, columns));
            tile.setOnClickListener(view -> {
                dialog.dismiss();
                if (app == null) choose(slot);
                else launch.accept(app);
            });
            if (app != null) tile.setOnLongClickListener(view -> {
                dialog.dismiss();
                new AlertDialog.Builder(owner).setTitle(label(app))
                        .setItems(new String[]{"Replace favorite", "Remove favorite"}, (d, index) -> {
                            if (index == 0) choose(slot);
                            else {
                                prefs.edit().remove(slotKey(slot)).apply();
                                show();
                            }
                        }).setNegativeButton("Close", (d, which) -> show()).show();
                return true;
            });
        }
        LinearLayout more = makeTile("All apps", null);
        grid.addView(more, params(SLOT_COUNT, columns));
        more.setOnClickListener(view -> {
            dialog.dismiss();
            if (installed.isEmpty()) show();
            else AppGrid.show(owner, "All apps · Hold to add a favorite", installed, launch, this::pin);
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            int width = Math.min(owner.getResources().getDisplayMetrics().widthPixels - px(16), px(775));
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void seedFavorites() {
        if (prefs.getBoolean("favoritesInitialized", false)) return;
        SharedPreferences.Editor edit = prefs.edit().putBoolean("favoritesInitialized", true);
        int slot = 0;
        for (String wanted : SUGGESTIONS) {
            for (ResolveInfo app : installed) {
                if (wanted.equals(label(app).trim().toLowerCase(Locale.ROOT))) {
                    edit.putString(slotKey(slot++), key(app));
                    break;
                }
            }
        }
        edit.apply();
    }

    private ResolveInfo favorite(int slot) {
        return byComponent.get(prefs.getString(slotKey(slot), ""));
    }

    private void choose(int slot) {
        if (installed.isEmpty()) {
            owner.toast("No apps found.");
            show();
        } else {
            AppGrid.show(owner, "Choose favorite", installed, app -> set(slot, app));
        }
    }

    private void pin(ResolveInfo app) {
        for (int i = 0; i < SLOT_COUNT; i++) {
            ResolveInfo existing = favorite(i);
            if (existing != null && key(existing).equals(key(app))) {
                show();
                return;
            }
        }
        String[] slots = new String[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            ResolveInfo existing = favorite(i);
            if (existing == null) {
                set(i, app);
                return;
            }
            slots[i] = label(existing);
        }
        new AlertDialog.Builder(owner).setTitle("Replace a favorite")
                .setItems(slots, (dialog, slot) -> set(slot, app))
                .setNegativeButton("Close", (dialog, button) -> show()).show();
    }

    private void set(int slot, ResolveInfo app) {
        SharedPreferences.Editor edit = prefs.edit();
        String selected = key(app);
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (i != slot && selected.equals(prefs.getString(slotKey(i), ""))) edit.remove(slotKey(i));
        }
        edit.putString(slotKey(slot), selected).apply();
        show();
    }

    private LinearLayout makeTile(String label, ResolveInfo app) {
        LinearLayout tile = new LinearLayout(owner);
        tile.setGravity(Gravity.CENTER);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setContentDescription(label);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff191b1d);
        background.setCornerRadius(px(9));
        tile.setBackground(background);
        if (app == null) {
            TextView mark = new TextView(owner);
            mark.setGravity(Gravity.CENTER);
            mark.setText("+");
            mark.setTextColor(Color.WHITE);
            mark.setTextSize(27);
            tile.addView(mark, new LinearLayout.LayoutParams(px(37), px(34)));
        } else {
            Drawable drawable = app.loadIcon(owner.getPackageManager());
            ImageView image = new ImageView(owner);
            image.setImageDrawable(drawable);
            tile.addView(image, new LinearLayout.LayoutParams(px(34), px(34)));
        }
        TextView text = new TextView(owner);
        text.setText(label);
        text.setTextColor(Color.WHITE);
        text.setTextSize(13);
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(2);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setPadding(px(3), px(4), px(3), 0);
        tile.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return tile;
    }

    private GridLayout.LayoutParams params(int index, int columns) {
        GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                GridLayout.spec(index / columns), GridLayout.spec(index % columns, 1f));
        params.width = 0;
        params.height = px(81);
        params.setMargins(px(4), px(4), px(4), px(4));
        return params;
    }

    private int px(int dp) {
        return Math.round(owner.getResources().getDisplayMetrics().density * dp);
    }

    private String label(ResolveInfo app) {
        return app.loadLabel(owner.getPackageManager()).toString();
    }

    private static String key(ResolveInfo app) {
        return new ComponentName(app.activityInfo.packageName, app.activityInfo.name).flattenToString();
    }

    private static String slotKey(int slot) {
        return "favoriteApp" + slot;
    }
}

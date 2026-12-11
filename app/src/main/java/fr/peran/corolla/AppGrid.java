package fr.peran.corolla;

import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

final class AppGrid {
    private AppGrid() {}

    static void show(MainActivity activity, String title, List<ResolveInfo> apps, Consumer<ResolveInfo> action) {
        show(activity, title, apps, action, null);
    }

    static void show(MainActivity activity, String title, List<ResolveInfo> apps, Consumer<ResolveInfo> action,
                     Consumer<ResolveInfo> longAction) {
        float density = activity.getResources().getDisplayMetrics().density;
        int tile = Math.round(density * 94);
        int gutter = Math.round(density * 8);
        int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
        int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
        int width = Math.min(screenWidth - gutter * 4, Math.round(900 * density));
        int height = Math.min(Math.round(screenHeight * .64f), Math.round(density * 350));
        PackageManager manager = activity.getPackageManager();
        GridView grid = new GridView(activity);
        grid.setNumColumns(Math.max(2, Math.min(7, width / (tile + gutter))));
        grid.setHorizontalSpacing(gutter);
        grid.setVerticalSpacing(gutter);
        grid.setPadding(gutter * 2, gutter, gutter * 2, gutter);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setClipToPadding(false);
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return apps.size(); }
            @Override public ResolveInfo getItem(int position) { return apps.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View recycled, ViewGroup parent) {
                LinearLayout cell = recycled == null ? tile(activity, density, tile) : (LinearLayout) recycled;
                ResolveInfo app = getItem(position);
                CharSequence label = app.loadLabel(manager);
                ((ImageView) cell.getChildAt(0)).setImageDrawable(app.loadIcon(manager));
                ((TextView) cell.getChildAt(1)).setText(label);
                cell.setContentDescription(label);
                return cell;
            }
        });
        LinearLayout wrapper = new LinearLayout(activity);
        wrapper.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setView(wrapper)
                .setNegativeButton("Close", null).create();
        grid.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            action.accept(apps.get(position));
        });
        if (longAction != null) {
            grid.setOnItemLongClickListener((parent, view, position, id) -> {
                dialog.dismiss();
                longAction.accept(apps.get(position));
                return true;
            });
        }
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static LinearLayout tile(MainActivity activity, float density, int height) {
        int iconSize = Math.round(density * 36);
        LinearLayout tile = new LinearLayout(activity);
        tile.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height));
        tile.setGravity(Gravity.CENTER);
        tile.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff191b1d);
        background.setCornerRadius(density * 8);
        tile.setBackground(background);
        ImageView icon = new ImageView(activity);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
        TextView label = new TextView(activity);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(Color.WHITE);
        label.setTextSize(13);
        label.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(3, Math.round(density * 5), 3, 0);
        tile.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return tile;
    }
}

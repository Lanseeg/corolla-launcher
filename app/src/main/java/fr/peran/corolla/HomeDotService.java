package fr.peran.corolla;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Toast;

public final class HomeDotService extends Service {
    private static final String CHANNEL = "home_dot";
    private static final String STOP = "fr.peran.corolla.STOP_DOT";
    private WindowManager windows;
    private WindowManager.LayoutParams layout;
    private View dot;
    private SharedPreferences prefs;
    private int downX, downY, startX, startY;
    private boolean moved;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        if (intent != null && STOP.equals(intent.getAction())) {
            prefs.edit().putBoolean("dot", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (dot != null) return START_STICKY;
        if (!prefs.getBoolean("dot", false) || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        NotificationChannel channel = new NotificationChannel(CHANNEL, "Home dot", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        int pendingFlags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 1, home(), pendingFlags);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, HomeDotService.class)
                .setAction(STOP), pendingFlags);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.launcher)
                .setContentTitle("Corolla · Home dot active")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Disable", stop).build())
                .build();
        startForeground(61, notification);

        windows = getSystemService(WindowManager.class);
        int size = Math.round(48 * getResources().getDisplayMetrics().density);
        layout = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.LEFT;
        Point limit = bounds();
        layout.x = prefs.getInt("dotX", limit.x);
        layout.y = prefs.getInt("dotY", limit.y / 2);
        clamp(limit);

        View view = new View(this);
        view.setContentDescription("Return to Corolla Launcher");
        view.setBackgroundResource(R.drawable.home_dot);
        view.setOnClickListener(v -> {
            bounce(v);
            try {
                startActivity(home());
            } catch (IllegalStateException | SecurityException error) {
                Toast.makeText(this, "Android blocked the return to Home.", Toast.LENGTH_SHORT).show();
            }
        });
        view.setOnTouchListener((v, event) -> {
            int x = (int) event.getRawX();
            int y = (int) event.getRawY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    startX = layout.x;
                    startY = layout.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int threshold = ViewConfiguration.get(this).getScaledTouchSlop();
                    if (Math.abs(x - downX) > threshold || Math.abs(y - downY) > threshold) moved = true;
                    if (moved) {
                        layout.x = startX + x - downX;
                        layout.y = startY + y - downY;
                        reposition();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) prefs.edit().putInt("dotX", layout.x).putInt("dotY", layout.y).apply();
                    else v.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return false;
            }
        });
        try {
            windows.addView(view, layout);
            dot = view;
        } catch (WindowManager.BadTokenException | SecurityException error) {
            prefs.edit().putBoolean("dot", false).apply();
            Toast.makeText(this, "Overlay permission was denied by the unit.", Toast.LENGTH_SHORT).show();
            stopSelf();
        }
        return dot == null ? START_NOT_STICKY : START_STICKY;
    }

    private static void bounce(View view) {
        ObjectAnimator x = ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, .84f, 1.16f, .96f, 1f);
        ObjectAnimator y = ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, .84f, 1.16f, .96f, 1f);
        AnimatorSet bounce = new AnimatorSet();
        bounce.playTogether(x, y);
        bounce.setDuration(460);
        bounce.start();
    }

    private Intent home() {
        return new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    @SuppressWarnings("deprecation")
    private Point bounds() {
        Point size = new Point();
        windows.getDefaultDisplay().getSize(size);
        return new Point(Math.max(0, size.x - layout.width), Math.max(0, size.y - layout.height));
    }

    private void clamp(Point limit) {
        layout.x = Math.min(limit.x, Math.max(0, layout.x));
        layout.y = Math.min(limit.y, Math.max(0, layout.y));
    }

    private void reposition() {
        clamp(bounds());
        if (dot != null) windows.updateViewLayout(dot, layout);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (dot != null) reposition();
    }

    @Override public void onDestroy() {
        if (dot != null) {
            windows.removeViewImmediate(dot);
            dot = null;
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}

package fr.peran.corolla;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.util.Log;

public final class HomeDotStartup extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        if (!context.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean("dot", false)
                || !Settings.canDrawOverlays(context)) return;
        try {
            context.startForegroundService(new Intent(context, HomeDotService.class));
        } catch (IllegalStateException | SecurityException error) {
            Log.w("Corolla", "Home dot could not start automatically", error);
        }
    }
}

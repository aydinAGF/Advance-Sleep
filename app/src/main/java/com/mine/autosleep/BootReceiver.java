package com.mine.autosleep;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "BootReceiver";
    private final AlarmBroadcastReceiver alarmBroadcastReceiver = new AlarmBroadcastReceiver();

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        boolean isBoot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean isRescheduleEvent = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action);

        if (!isBoot && !isRescheduleEvent) return;

        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);

        if (isBoot) {
            // Radios, Doze, and sensor privacy reset across reboot; clear stale active sleep state.
            SleepController.clearStateAfterReboot(sp);
        }

        if (sp.getBoolean(Constants.APP_IS_ENABLED, false)) {
            alarmBroadcastReceiver.setAlarms(context);
            if (!isBoot && SleepController.isSleepActive(context)) {
                Intent sync = new Intent(context, AutoSleepService.class);
                sync.putExtra(Constants.ID, Constants.ID_SYNC_SCHEDULE);
                sync.putExtra(Constants.ORIGIN, Constants.ORIGIN_MANUAL);
                AutoSleepService.enqueue(context, sync);
            }
        } else {
            alarmBroadcastReceiver.cancelAlarms(context);
        }

        Log.d(TAG, "Handled " + action + ", enabled=" + sp.getBoolean(Constants.APP_IS_ENABLED, false));
    }
}

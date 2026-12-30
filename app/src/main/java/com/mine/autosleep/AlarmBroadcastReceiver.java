package com.mine.autosleep;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.preference.PreferenceManager;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

public class AlarmBroadcastReceiver extends android.content.BroadcastReceiver {

    private static final String TAG = "AlarmBroadcastReceiver";
    private AlarmManager alarmManager;
    private static final SimpleDateFormat SDF_1 = new SimpleDateFormat("dd/MM", Locale.getDefault());
    private static final SimpleDateFormat SDF_2 = new SimpleDateFormat("HH:mm", Locale.getDefault());

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;

        String action = intent.getAction();

        // Catch the Cancel action from the countdown notification
        if (Constants.ACTION_CANCEL_COUNTDOWN.equals(action)) {
            SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
            AutoSleepService.cancelCountdown(context, settings);

            if (settings.getBoolean(Constants.APP_IS_ENABLED, false)) {
                if (scheduleNextCycle(context, System.currentTimeMillis() + 60_000L) == null) {
                    cancelAlarms(context);
                }
            }
            return;
        }

        // Catch the Delay action from the notification
        if (Constants.ACTION_DELAY_SLEEP.equals(action)) {
            SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
            AutoSleepService.cancelCountdown(context, settings);

            int delayMins = 0;
            try {
                delayMins = Integer.parseInt(settings.getString(Constants.PREF_DELAY_TIMER, "0"));
            } catch (Exception ignored) {}

            if (delayMins > 0) {
                // Schedule the new Enable alarm for [delayMins] in the future
                AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
                if (am != null) {
                    Intent intentEnable = new Intent(context, AlarmBroadcastReceiver.class);
                    intentEnable.putExtra(Constants.ID, Constants.ID_ENABLE);
                    PendingIntent piEnable = PendingIntent.getBroadcast(context, Constants.ID_ENABLE, intentEnable, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

                    scheduleExactAlarm(context, am, System.currentTimeMillis() + (delayMins * 60 * 1000L), piEnable);
                }
            }
            return;
        }

        int id = intent.getIntExtra(Constants.ID, 0);

        Intent work = new Intent(context, AutoSleepService.class);
        work.putExtra(Constants.ID, id);
        work.putExtra(Constants.ORIGIN, Constants.ORIGIN_ALARM);

        if (id == Constants.ID_ENABLE) {
            SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
            work.putExtra(Constants.END, settings.getString(Constants.DISABLE_SLEEP_TIME, "08:00"));
        }

        AutoSleepService.enqueue(context, work);
    }

    public String setAlarms(Context context) {
        Calendar now = Calendar.getInstance();
        Calendar calendarStart = scheduleNextCycle(context, now.getTimeInMillis());
        if (calendarStart == null) {
            return "No day was checked in Settings";
        }

        if (now.get(Calendar.YEAR) == calendarStart.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == calendarStart.get(Calendar.DAY_OF_YEAR)) {
            return context.getString(R.string.toast_next_sleep_today) + " " + SDF_2.format(calendarStart.getTime());
        } else {
            return "Next sleep on " + SDF_1.format(calendarStart.getTime()) + " at " + SDF_2.format(calendarStart.getTime());
        }
    }

    private Calendar scheduleNextCycle(Context context, long minStartMillis) {
        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
        String enableAutoSleep = settings.getString(Constants.ENABLE_SLEEP_TIME, "23:00");
        String disableAutoSleep = settings.getString(Constants.DISABLE_SLEEP_TIME, "08:00");

        String[] enable = enableAutoSleep.split(":");
        String[] disable = disableAutoSleep.split(":");

        Calendar calendarStart = Calendar.getInstance();
        Calendar calendarEnd = Calendar.getInstance();

        int startHour = 23, startMin = 0;
        try {
            startHour = Integer.parseInt(enable[0]);
            startMin = Integer.parseInt(enable[1]);
        } catch (Exception ignored) {}

        int endHour = 8, endMin = 0;
        try {
            endHour = Integer.parseInt(disable[0]);
            endMin = Integer.parseInt(disable[1]);
        } catch (Exception ignored) {}

        calendarStart.set(Calendar.HOUR_OF_DAY, startHour);
        calendarStart.set(Calendar.MINUTE, startMin);
        calendarStart.set(Calendar.SECOND, 0);
        calendarStart.set(Calendar.MILLISECOND, 0);

        calendarEnd.set(Calendar.HOUR_OF_DAY, endHour);
        calendarEnd.set(Calendar.MINUTE, endMin);
        calendarEnd.set(Calendar.SECOND, 0);
        calendarEnd.set(Calendar.MILLISECOND, 0);

        if (!findNextStartDay(context, minStartMillis, calendarStart)) {
            return null;
        }

        boolean endOnNextDay = settings.getBoolean(Constants.START_ON_NEXT_DAY, false);

        calendarEnd.set(Calendar.YEAR, calendarStart.get(Calendar.YEAR));
        calendarEnd.set(Calendar.DAY_OF_YEAR, calendarStart.get(Calendar.DAY_OF_YEAR));

        if (endOnNextDay) {
            calendarEnd.add(Calendar.DATE, 1);
        } else if (calendarEnd.before(calendarStart)) {
            calendarEnd.add(Calendar.DATE, 1);
        }

        Intent intentEnable = new Intent(context, AlarmBroadcastReceiver.class);
        intentEnable.putExtra(Constants.ID, Constants.ID_ENABLE);

        Intent intentDisable = new Intent(context, AlarmBroadcastReceiver.class);
        intentDisable.putExtra(Constants.ID, Constants.ID_DISABLE);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        PendingIntent piEnable = PendingIntent.getBroadcast(context, Constants.ID_ENABLE, intentEnable, flags);
        PendingIntent piDisable = PendingIntent.getBroadcast(context, Constants.ID_DISABLE, intentDisable, flags);

        alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);

        if (alarmManager != null) {
            scheduleExactAlarm(context, alarmManager, calendarStart.getTimeInMillis(), piEnable);
            scheduleExactAlarm(context, alarmManager, calendarEnd.getTimeInMillis(), piDisable);
        }

        setAlarmAfterReboot(context, true);
        return calendarStart;
    }

    private boolean findNextStartDay(Context context, long minStartMillis, Calendar start) {
        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
        for (int i = 0; i <= 7; i++) {
            Calendar checkCycle = (Calendar) start.clone();
            checkCycle.add(Calendar.DATE, i);
            if (checkCycle.getTimeInMillis() <= minStartMillis) continue;

            int dayOfWeek = checkCycle.get(Calendar.DAY_OF_WEEK);
            if (settings.getBoolean("switch_" + dayOfWeek, true)) {
                start.add(Calendar.DATE, i);
                return true;
            }
        }
        return false;
    }

    public void cancelAlarms(Context context) {
        alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);

        Intent intentEnable = new Intent(context, AlarmBroadcastReceiver.class);
        Intent intentDisable = new Intent(context, AlarmBroadcastReceiver.class);

        PendingIntent piEnable = PendingIntent.getBroadcast(context, Constants.ID_ENABLE, intentEnable, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent piDisable = PendingIntent.getBroadcast(context, Constants.ID_DISABLE, intentDisable, PendingIntent.FLAG_IMMUTABLE);

        if (alarmManager != null) {
            alarmManager.cancel(piEnable);
            alarmManager.cancel(piDisable);
        }

        setAlarmAfterReboot(context, false);
    }

    static void scheduleExactAlarm(Context context, AlarmManager am, long triggerAtMillis, PendingIntent operation) {
        if (am == null || operation == null) return;
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        boolean useAlarmClock = sp.getBoolean(Constants.PREF_USE_ALARM_CLOCK, false);

        if (useAlarmClock) {
            Intent showIntent = new Intent(context, MainActivity.class);
            PendingIntent showPi = PendingIntent.getActivity(
                    context,
                    0,
                    showIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            try {
                AlarmManager.AlarmClockInfo info = new AlarmManager.AlarmClockInfo(triggerAtMillis, showPi);
                am.setAlarmClock(info, operation);
                return;
            } catch (SecurityException e) {
                Log.w(TAG, "setAlarmClock failed, falling back to setExactAndAllowWhileIdle", e);
            }
        }

        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
        } catch (SecurityException e) {
            Log.w(TAG, "setExactAndAllowWhileIdle failed, falling back to setAndAllowWhileIdle", e);
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
        }
    }

    private void setAlarmAfterReboot(Context context, boolean keep) {
        ComponentName receiver = new ComponentName(context, BootReceiver.class);
        PackageManager pm = context.getPackageManager();

        pm.setComponentEnabledSetting(
                receiver,
                keep ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
        );
    }
}

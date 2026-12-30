package com.mine.autosleep;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.preference.PreferenceManager;
import android.service.quicksettings.TileService;
import android.support.v4.app.NotificationCompat;
import android.util.Log;

public class AutoSleepService extends Service {
    private static final String TAG = "AutoSleepService";
    private static final long WAKE_LOCK_TIMEOUT_MS = 360_000L;
    private static final Object WAKE_LOCK_SYNC = new Object();
    private static final Object COUNTDOWN_LOCK = new Object();
    private static PowerManager.WakeLock sWakeLock;
    private static int sPendingCount = 0;

    private HandlerThread workerThread;
    private Handler workerHandler;

    static void enqueue(Context context, Intent work) {
        if (context == null || work == null) return;
        Context appCtx = context.getApplicationContext();
        acquireWakeLock(appCtx);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appCtx.startForegroundService(work);
            } else {
                appCtx.startService(work);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to start AutoSleepService", e);
            releaseWakeLockOnError();
        }
    }

    private static void acquireWakeLock(Context appCtx) {
        synchronized (WAKE_LOCK_SYNC) {
            if (sWakeLock == null) {
                PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    sWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                            "AdvanceSleep:AutoSleepWakeLock");
                    sWakeLock.setReferenceCounted(false);
                }
            }
            sPendingCount++;
            if (sWakeLock != null) {
                sWakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
            }
        }
    }

    private static void releaseWakeLockOnError() {
        synchronized (WAKE_LOCK_SYNC) {
            if (sPendingCount > 0) {
                sPendingCount--;
            }
            if (sPendingCount == 0 && sWakeLock != null && sWakeLock.isHeld()) {
                try {
                    sWakeLock.release();
                } catch (RuntimeException ignored) {}
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannelIfNeeded();
        workerThread = new HandlerThread("AutoSleepWorker");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannelIfNeeded();
            startForeground(Constants.NOTIF_ID_SERVICE, buildForegroundNotification());
        }

        final Intent taskIntent = intent;
        final int taskStartId = startId;
        workerHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (taskIntent != null) {
                        onHandleWork(taskIntent);
                    }
                } finally {
                    finishTask(taskStartId);
                }
            }
        });
        return START_NOT_STICKY;
    }

    private void finishTask(int startId) {
        synchronized (WAKE_LOCK_SYNC) {
            if (sPendingCount > 0) {
                sPendingCount--;
            }
            if (sPendingCount == 0) {
                if (sWakeLock != null && sWakeLock.isHeld()) {
                    try {
                        sWakeLock.release();
                    } catch (RuntimeException ignored) {}
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    stopForeground(true);
                }
                stopSelf(startId);
            }
        }
    }

    private Notification buildForegroundNotification() {
        return new NotificationCompat.Builder(this, Constants.NOTIF_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_autosleep)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.sleep_mode))
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (workerThread != null) {
            workerThread.quitSafely();
        }
        super.onDestroy();
    }

    protected void onHandleWork(Intent intent) {
        if (intent == null) return;

        int id = intent.getIntExtra(Constants.ID, 0);
        String origin = intent.getStringExtra(Constants.ORIGIN);
        Log.d(TAG, "onHandleWork id=" + id + " origin=" + origin);

        if (id == Constants.ID_ENABLE) {
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
            boolean showNotif = sp.getBoolean("notification_sleep_started", true);

            // Check if device is in use (Screen ON or in an active phone call)
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            boolean isScreenOn = pm != null && pm.isInteractive();
            
            // Using AudioManager bypasses the need for READ_PHONE_STATE permissions
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            boolean isInCall = am != null && (am.getMode() == android.media.AudioManager.MODE_IN_CALL || am.getMode() == android.media.AudioManager.MODE_IN_COMMUNICATION);
			
            boolean inUse = isScreenOn || isInCall;
            boolean isManualTrigger = Constants.ORIGIN_MANUAL.equals(origin);
            boolean alreadyActive = SleepController.isSleepActive(this);
			
            if (inUse && showNotif && !isManualTrigger && !alreadyActive) {
                int countdownSecs = 60;

                try { countdownSecs = Integer.parseInt(sp.getString(Constants.PREF_POPUP_COUNTDOWN, "60")); } catch (Exception ignored){}
                countdownSecs = Math.min(countdownSecs, 300);

                int delayMins = 0;
                try { delayMins = Integer.parseInt(sp.getString(Constants.PREF_DELAY_TIMER, "0")); } catch (Exception ignored){}
                delayMins = Math.min(delayMins, 30);

                // Reset the cancel flag
                synchronized (COUNTDOWN_LOCK) {
                    sp.edit().putBoolean(Constants.PREF_CANCEL_COUNTDOWN, false).apply();
                }

                if (countdownSecs > 0) {
                    boolean playedSound = false;

                    for (int i = countdownSecs; i > 0; i--) {
                        if (!showCountdownNotification(sp, i, delayMins, isInCall, !playedSound)) {
                            cancelCountdown(this, sp);
                            return; // Exit completely. Countdown was delayed or cancelled.
                        }
                        playedSound = true;

                        synchronized (COUNTDOWN_LOCK) {
                            if (sp.getBoolean(Constants.PREF_CANCEL_COUNTDOWN, false)) {
                                break;
                            }
                            try {
                                COUNTDOWN_LOCK.wait(1000L);
                            } catch (InterruptedException ignored) {}
                        }
                    }

                    if (sp.getBoolean(Constants.PREF_CANCEL_COUNTDOWN, false)) {
                        cancelCountdown(this, sp);
                        return;
                    }
                }

                // Countdown finished without interruption. Clear notification and proceed to sleep.
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(Constants.NOTIF_ID_COUNTDOWN);
            }

            SleepController.enterSleep(this);

            boolean serviceEnabled = sp.getBoolean(Constants.APP_IS_ENABLED, false);
            applySleepScheduleAndNotification(sp, serviceEnabled);
            requestTileUpdate(this);

        } else if (id == Constants.ID_DISABLE) {
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
            cancelCountdown(this, sp);

            // Always exit sleep (restores radios/airplane/Doze)
            SleepController.exitSleep(this);

            // Clear any sleep notification
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(Constants.NOTIF_ID_SLEEP);
            }

            // Clear persisted exit epoch
            sp.edit().remove(Constants.PREF_SCHEDULED_EXIT_AT).apply();

            // Keep schedule on priority: when schedule is enabled, keep next scheduled cycle active
            if (sp.getBoolean(Constants.APP_IS_ENABLED, false)) {
                cancelExitAlarm(this);
                AlarmBroadcastReceiver r = new AlarmBroadcastReceiver();
                r.setAlarms(getApplicationContext());
            }

            requestTileUpdate(this);

        } else if (id == Constants.ID_SYNC_SCHEDULE) {
            if (!SleepController.isSleepActive(this)) return;
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
            boolean serviceEnabled = sp.getBoolean(Constants.APP_IS_ENABLED, false);
            applySleepScheduleAndNotification(sp, serviceEnabled);
        }
    }

    private void applySleepScheduleAndNotification(SharedPreferences sp, boolean serviceEnabled) {
        if (serviceEnabled) {
            long exitAt = computeNextEndEpoch(this);
            ensureExitAlarm(this, exitAt);
            sp.edit().putLong(Constants.PREF_SCHEDULED_EXIT_AT, exitAt).apply();

            if (sp.getBoolean("notification_sleep_started", true)) {
                sendPersistentSleepNotification(exitAt);
            }
        } else {
            // Service status OFF → manual/indefinite sleep
            cancelExitAlarm(this);
            sp.edit().remove(Constants.PREF_SCHEDULED_EXIT_AT).apply();

            if (sp.getBoolean("notification_sleep_started", true)) {
                sendPersistentSleepNotificationIndefinite();
            }
        }
    }

    private static void requestTileUpdate(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                        context,
                        new ComponentName(context, SleepTileService.class)
                );
            } catch (Exception e) {
                Log.w(TAG, "requestListeningState failed", e);
            }
        }
    }

    static void cancelCountdown(Context context, SharedPreferences sp) {
        synchronized (COUNTDOWN_LOCK) {
            sp.edit().putBoolean(Constants.PREF_CANCEL_COUNTDOWN, true).apply();
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(Constants.NOTIF_ID_COUNTDOWN);
            }
            COUNTDOWN_LOCK.notifyAll();
        }
    }

    private boolean showCountdownNotification(SharedPreferences sp, int secondsLeft, int delayMins, boolean isInCall, boolean playSound) {
        createUrgentNotificationChannelIfNeeded();

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, Constants.NOTIF_CHANNEL_ID_URGENT)
                .setSmallIcon(R.drawable.ic_stat_autosleep)
                .setContentTitle("Sleep Mode Imminent")
                .setContentText("Advance Sleep will trigger in " + secondsLeft + " seconds.")
                .setOngoing(true)
                .setOnlyAlertOnce(true) // Ensures it doesn't vibrate/ding on every second tick
                .setPriority(NotificationCompat.PRIORITY_HIGH); // Required for Heads-Up popup

        // Only add the Delay button if the timer is greater than 0
        if (delayMins > 0) {
            Intent delayIntent = new Intent(this, AlarmBroadcastReceiver.class);
            delayIntent.setAction(Constants.ACTION_DELAY_SLEEP);
            PendingIntent delayPi = PendingIntent.getBroadcast(
                    this,
                    2,
                    delayIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            b.addAction(0, "Delay (" + delayMins + "m)", delayPi);
        }

        Intent cancelIntent = new Intent(this, AlarmBroadcastReceiver.class);
        cancelIntent.setAction(Constants.ACTION_CANCEL_COUNTDOWN);
        PendingIntent cancelPi = PendingIntent.getBroadcast(
                this,
                3,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        b.addAction(0, getString(R.string.countdown_cancel), cancelPi);

        Notification notification = b.build();
        synchronized (COUNTDOWN_LOCK) {
            if (sp.getBoolean(Constants.PREF_CANCEL_COUNTDOWN, false)) {
                return false;
            }
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(Constants.NOTIF_ID_COUNTDOWN, notification);
        }

        // Handle Audio Routing for Active Calls
        if (playSound && isInCall) {
            playInEarSound();
        }
        return true;
    }

    private void playInEarSound() {
        try {
            android.net.Uri uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION);
            android.media.MediaPlayer mp = new android.media.MediaPlayer();
            mp.setDataSource(this, uri);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mp.setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
            } else {
                mp.setAudioStreamType(android.media.AudioManager.STREAM_VOICE_CALL);
            }
            mp.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(android.media.MediaPlayer mediaPlayer) {
                    mediaPlayer.release();
                }
            });
            mp.prepare();
            mp.start();
        } catch (Exception e) {
            Log.e(TAG, "Error playing in-ear sound", e);
        }
    }

    private void createUrgentNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            // Using IMPORTANCE_HIGH to guarantee the tooltip drops down over the screen
            NotificationChannel ch = new NotificationChannel(
                    Constants.NOTIF_CHANNEL_ID_URGENT,
                    "Sleep Mode Warnings",
                    NotificationManager.IMPORTANCE_HIGH
            );
            nm.createNotificationChannel(ch);
        }
    }

    private long computeNextEndEpoch(Context ctx) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(ctx);
        String endStr = sp.getString(Constants.DISABLE_SLEEP_TIME, "08:00");

        int hh = 8, mm = 0;
        try {
            String[] parts = endStr.split(":");
            hh = Integer.parseInt(parts[0]);
            mm = Integer.parseInt(parts[1]);
        } catch (Throwable ignored) {}

        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar end = (java.util.Calendar) now.clone();
        end.set(java.util.Calendar.HOUR_OF_DAY, hh);
        end.set(java.util.Calendar.MINUTE, mm);
        end.set(java.util.Calendar.SECOND, 0);
        end.set(java.util.Calendar.MILLISECOND, 0);

        if (end.getTimeInMillis() <= now.getTimeInMillis()) {
            end.add(java.util.Calendar.DATE, 1);
        }
        return end.getTimeInMillis();
    }

    private void ensureExitAlarm(Context ctx, long triggerAtMillis) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);

        Intent intentDisable = new Intent(ctx, AlarmBroadcastReceiver.class);
        intentDisable.putExtra(Constants.ID, Constants.ID_DISABLE);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent piDisable = PendingIntent.getBroadcast(ctx, Constants.ID_DISABLE, intentDisable, flags);

        if (am != null) {
            AlarmBroadcastReceiver.scheduleExactAlarm(ctx, am, triggerAtMillis, piDisable);
        }
    }

    private void cancelExitAlarm(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent intentDisable = new Intent(ctx, AlarmBroadcastReceiver.class);
        intentDisable.putExtra(Constants.ID, Constants.ID_DISABLE);
        PendingIntent piDisable = PendingIntent.getBroadcast(ctx, Constants.ID_DISABLE, intentDisable, PendingIntent.FLAG_IMMUTABLE);
        am.cancel(piDisable);
    }

    private void sendPersistentSleepNotification(long exitEpoch) {
        createNotificationChannelIfNeeded();

        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
        String endOfSleep = sdf.format(new java.util.Date(exitEpoch));

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent exitNow = new Intent(this, ExitNowReceiver.class);
        exitNow.setAction(Constants.ACTION_EXIT_NOW);
        PendingIntent exitNowPi = PendingIntent.getBroadcast(
                this,
                1,
                exitNow,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, Constants.NOTIF_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_autosleep)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(String.format(getString(R.string.notification_content), endOfSleep))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .addAction(0, getString(R.string.exit_now), exitNowPi);

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(Constants.NOTIF_ID_SLEEP, b.build());
    }

    private void sendPersistentSleepNotificationIndefinite() {
        createNotificationChannelIfNeeded();

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent exitNow = new Intent(this, ExitNowReceiver.class);
        exitNow.setAction(Constants.ACTION_EXIT_NOW);
        PendingIntent exitNowPi = PendingIntent.getBroadcast(
                this,
                1,
                exitNow,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String content = "Until you turn it off";

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, Constants.NOTIF_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_autosleep)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(content)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .addAction(0, getString(R.string.exit_now), exitNowPi);

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(Constants.NOTIF_ID_SLEEP, b.build());
    }

    private void createNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            NotificationChannel ch = new NotificationChannel(
                    Constants.NOTIF_CHANNEL_ID,
                    getString(R.string.notification_title),
                    NotificationManager.IMPORTANCE_LOW
            );
            nm.createNotificationChannel(ch);
        }
    }
}

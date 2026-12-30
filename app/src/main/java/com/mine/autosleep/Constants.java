package com.mine.autosleep;

public class Constants {

    static final String APP_IS_ENABLED = "appEnabled";
    static final String ENABLE_SLEEP_TIME = "enableSleepTime";
    static final String DISABLE_SLEEP_TIME = "disableSleepTime";
    static final String START_ON_NEXT_DAY = "startOnNextDay";
    static final String PREF_SCHEDULED_EXIT_AT = "scheduled_exit_at_epoch";
    public static final String ID = "id";
    public static final int ID_ENABLE = 1;
    public static final int ID_DISABLE = 2;
    public static final int ID_SYNC_SCHEDULE = 3;
    public static final String END = "end";
    public static final String ORIGIN = "origin";
    public static final String ORIGIN_ALARM = "alarm";
    public static final String ORIGIN_MANUAL = "manual";

    // Sleep action preferences (default true)
    static final String PREF_ENABLE_AIRPLANE_MODE = "enable_airplane_mode";
    static final String PREF_DISABLE_WIFI = "disable_wifi";
    static final String PREF_DISABLE_BLUETOOTH = "disable_bluetooth";
    static final String PREF_FORCE_DOZE = "force_doze";
    static final String PREF_DISABLE_SENSORS = "disable_sensors";

    // Sleep mode state + snapshot (restore always)
    static final String PREF_SLEEP_ACTIVE = "sleepActive";
    static final String SNAP_AIRPLANE = "snap_airplane";
    static final String SNAP_WIFI = "snap_wifi";
    static final String SNAP_BT = "snap_bt";

    // Wi‑Fi hardening snapshot
    static final String SNAP_WIFI_SCAN_ALWAYS = "snap_wifi_scan_always";
    static final String SNAP_WIFI_WAKEUP_ENABLED = "snap_wifi_wakeup_enabled";
    static final String SNAP_WIFI_UP_IFACES = "snap_wifi_up_ifaces";
    static final String SNAP_VALID = "snap_valid";

    // Snapshot flags recording which actions were enabled at Sleep Mode entry
    static final String SNAP_APPLIED_AIRPLANE = "snap_applied_airplane";
    static final String SNAP_APPLIED_WIFI = "snap_applied_wifi";
    static final String SNAP_APPLIED_BT = "snap_applied_bt";
    static final String SNAP_APPLIED_DOZE = "snap_applied_doze";
    static final String SNAP_APPLIED_SENSORS = "snap_applied_sensors";

    // Notification + actions
    static final int NOTIF_ID_SLEEP = 1;
    static final int NOTIF_ID_SERVICE = 3;
    static final String NOTIF_CHANNEL_ID = "sleep_mode";
    static final String ACTION_EXIT_NOW = "com.agf.advancesleep.action.EXIT_NOW";

    // Scheduling preference (default false = setExactAndAllowWhileIdle without alarm icon)
    static final String PREF_USE_ALARM_CLOCK = "use_alarm_clock";

    // Actions & Notifications
    static final String PREF_POPUP_COUNTDOWN = "popup_countdown";
    static final String PREF_DELAY_TIMER = "delay_timer";
    static final String PREF_CANCEL_COUNTDOWN = "cancel_countdown";
    static final String ACTION_DELAY_SLEEP = "com.agf.advancesleep.action.DELAY_SLEEP";
    static final String ACTION_CANCEL_COUNTDOWN = "com.agf.advancesleep.action.CANCEL_COUNTDOWN";
    static final int NOTIF_ID_COUNTDOWN = 2;
    static final String NOTIF_CHANNEL_ID_URGENT = "sleep_mode_urgent";
}

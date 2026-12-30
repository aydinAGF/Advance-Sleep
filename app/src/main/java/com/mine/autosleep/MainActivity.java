package com.mine.autosleep;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.io.DataOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String TAG = "MainActivity";
    private final AlarmBroadcastReceiver sleepBroadcastReceiver = new AlarmBroadcastReceiver();
    private boolean batteryRequestShown = false;

    private SharedPreferences defaultPrefs;
    private TextView sleepStatusText;
    private Button btnEnableSleep;
    private Button btnDisableSleep;

    private final SharedPreferences.OnSharedPreferenceChangeListener sleepPrefListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                    if (Constants.PREF_SLEEP_ACTIVE.equals(key)
                            || Constants.PREF_SCHEDULED_EXIT_AT.equals(key)
                            || Constants.APP_IS_ENABLED.equals(key)) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                updateSleepControlUi();
                            }
                        });
                    }
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (RootUtil.isDeviceRooted()) {
            try {
                Process p = Runtime.getRuntime().exec("su");
                DataOutputStream os = new DataOutputStream(p.getOutputStream());
                String pkg = getApplicationContext().getPackageName();
                os.writeBytes("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS\n");
                os.writeBytes("dumpsys deviceidle whitelist +" + pkg + " >/dev/null 2>&1\n");
                if (Build.VERSION.SDK_INT >= 31) {
                    os.writeBytes("appops set " + pkg + " SCHEDULE_EXACT_ALARM allow >/dev/null 2>&1\n");
                }
                os.writeBytes("appops set " + pkg + " RUN_IN_BACKGROUND allow >/dev/null 2>&1\n");
                os.writeBytes("appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1\n");
                os.writeBytes("exit\n");
                os.flush();
            } catch (RuntimeException | IOException e) {
                Log.e(TAG, "Exception: " + e.getMessage());
            }
        } else {
            new AlertDialog.Builder(MainActivity.this)
                .setTitle(R.string.root_dialog_title)
                .setMessage(getString(R.string.root_dialog_desc_main) + "\n\n" + getString(R.string.root_dialog_desc_exit))
                .setCancelable(false)
                .setPositiveButton(R.string.root_dialog_ok_button, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        moveTaskToBack(true);
                        android.os.Process.killProcess(android.os.Process.myPid());
                        System.exit(1);
                    }
                }).show();
        }

        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        defaultPrefs = settings;

        sleepStatusText = (TextView) findViewById(R.id.sleepStatusText);
        btnEnableSleep = (Button) findViewById(R.id.btnEnableSleep);
        btnDisableSleep = (Button) findViewById(R.id.btnDisableSleep);

        btnEnableSleep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerManualSleep(true);
            }
        });

        btnDisableSleep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerManualSleep(false);
            }
        });

        final Switch switchApp = (Switch) findViewById(R.id.switchApp);
        final TextView disableSleepText = (TextView) findViewById(R.id.disableSleepText);
        final TextView editDisableSleep = (TextView) findViewById(R.id.editDisableSleep);
        final TextView enableSleepText = (TextView) findViewById(R.id.enableSleepText);
        final TextView editEnableSleep = (TextView) findViewById(R.id.editEnableSleep);

        final RadioGroup radioGroupStartDay = (RadioGroup) findViewById(R.id.radioGroupStartDay);
        final RadioButton radioToday = (RadioButton) findViewById(R.id.radioToday);
        final RadioButton radioTomorrow = (RadioButton) findViewById(R.id.radioTomorrow);

        boolean startNextDay = settings.getBoolean(Constants.START_ON_NEXT_DAY, false);
        if (startNextDay) {
            radioTomorrow.setChecked(true);
        } else {
            radioToday.setChecked(true);
        }

        boolean initialScheduleEnabled = settings.getBoolean(Constants.APP_IS_ENABLED, false);
        switchApp.setChecked(initialScheduleEnabled);
        for (View v : Arrays.asList(disableSleepText, editDisableSleep, enableSleepText, editEnableSleep, radioGroupStartDay)) {
            v.setEnabled(initialScheduleEnabled);
        }
        radioToday.setEnabled(initialScheduleEnabled);
        radioTomorrow.setEnabled(initialScheduleEnabled);

        if (initialScheduleEnabled) {
            sleepBroadcastReceiver.setAlarms(MainActivity.this);
            if (SleepController.isSleepActive(MainActivity.this)) {
                enqueueSyncSchedule();
            }
        }

        switchApp.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                sleepBroadcastReceiver.cancelAlarms(MainActivity.this);
                if (isChecked) {
                    String message = sleepBroadcastReceiver.setAlarms(MainActivity.this);
                    if (!message.isEmpty()) {
                        displayToast(message);
                    }
                }

                for (View v : Arrays.asList(disableSleepText, editDisableSleep, enableSleepText, editEnableSleep, radioGroupStartDay)) {
                    v.setEnabled(isChecked);
                }

                radioToday.setEnabled(isChecked);
                radioTomorrow.setEnabled(isChecked);

                SharedPreferences.Editor editor = settings.edit();
                editor.putBoolean(Constants.APP_IS_ENABLED, isChecked);
                editor.apply();

                if (SleepController.isSleepActive(MainActivity.this)) {
                    enqueueSyncSchedule();
                }
                updateSleepControlUi();
            }
        });

        radioGroupStartDay.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                SharedPreferences.Editor editor = settings.edit();
                editor.putBoolean(Constants.START_ON_NEXT_DAY, checkedId == R.id.radioTomorrow);
                editor.apply();

                rescheduleAlarmsIfEnabled(switchApp);
            }
        });

        editEnableSleep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTimePicker(editEnableSleep, 23, 0, switchApp);
            }
        });

        editDisableSleep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTimePicker(editDisableSleep, 8, 0, switchApp);
            }
        });

        editEnableSleep.setText(settings.getString(Constants.ENABLE_SLEEP_TIME, "23:00"));
        editDisableSleep.setText(settings.getString(Constants.DISABLE_SLEEP_TIME, "08:00"));

        updateSleepControlUi();

        bindActionSwitch(settings, R.id.switchAirplaneMode, Constants.PREF_ENABLE_AIRPLANE_MODE);
        bindActionSwitch(settings, R.id.switchDisableWifi, Constants.PREF_DISABLE_WIFI);
        bindActionSwitch(settings, R.id.switchDisableBluetooth, Constants.PREF_DISABLE_BLUETOOTH);
        bindActionSwitch(settings, R.id.switchForceDoze, Constants.PREF_FORCE_DOZE);
        bindActionSwitch(settings, R.id.switchDisableSensors, Constants.PREF_DISABLE_SENSORS);
    }

    private void showTimePicker(final TextView targetView, int fallbackHour, int fallbackMin, final Switch switchApp) {
        int hour = fallbackHour;
        int minute = fallbackMin;
        try {
            String[] parts = targetView.getText().toString().split(":");
            if (parts.length == 2) {
                int parsedHour = Integer.parseInt(parts[0].trim());
                int parsedMin = Integer.parseInt(parts[1].trim());
                if (parsedHour >= 0 && parsedHour <= 23 && parsedMin >= 0 && parsedMin <= 59) {
                    hour = parsedHour;
                    minute = parsedMin;
                }
            }
        } catch (NumberFormatException ignored) {}

        new TimePickerDialog(MainActivity.this, new TimePickerDialog.OnTimeSetListener() {
            @Override
            public void onTimeSet(TimePicker view, int hourOfDay, int minuteOfDay) {
                targetView.setText(String.format(Locale.getDefault(), "%02d:%02d", hourOfDay, minuteOfDay));
                saveClocks();
                rescheduleAlarmsIfEnabled(switchApp);
            }
        }, hour, minute, true).show();
    }

    private void bindActionSwitch(final SharedPreferences settings, int switchId, final String prefKey) {
        Switch actionSwitch = (Switch) findViewById(switchId);
        if (actionSwitch == null) return;
        actionSwitch.setChecked(settings.getBoolean(prefKey, true));
        actionSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                settings.edit().putBoolean(prefKey, isChecked).apply();
            }
        });
    }

    private void triggerManualSleep(boolean enable) {
        if (SleepController.isSleepActive(this) == enable) {
            updateSleepControlUi();
            return;
        }
        btnEnableSleep.setEnabled(false);
        btnDisableSleep.setEnabled(false);

        Intent work = new Intent(MainActivity.this, AutoSleepService.class);
        work.putExtra(Constants.ID, enable ? Constants.ID_ENABLE : Constants.ID_DISABLE);
        work.putExtra(Constants.ORIGIN, Constants.ORIGIN_MANUAL);
        AutoSleepService.enqueue(MainActivity.this, work);
    }

    private void rescheduleAlarmsIfEnabled(Switch switchApp) {
        if (!switchApp.isChecked()) return;
        sleepBroadcastReceiver.cancelAlarms(MainActivity.this);
        String message = sleepBroadcastReceiver.setAlarms(MainActivity.this);
        if (!message.isEmpty()) displayToast(message);
        if (SleepController.isSleepActive(MainActivity.this)) {
            enqueueSyncSchedule();
        }
    }

    private void enqueueSyncSchedule() {
        Intent work = new Intent(MainActivity.this, AutoSleepService.class);
        work.putExtra(Constants.ID, Constants.ID_SYNC_SCHEDULE);
        work.putExtra(Constants.ORIGIN, Constants.ORIGIN_MANUAL);
        AutoSleepService.enqueue(MainActivity.this, work);
    }

    private void updateSleepControlUi() {
        if (defaultPrefs == null || sleepStatusText == null || btnEnableSleep == null || btnDisableSleep == null) {
            return;
        }
        boolean sleepActive = defaultPrefs.getBoolean(Constants.PREF_SLEEP_ACTIVE, false);
        boolean scheduleEnabled = defaultPrefs.getBoolean(Constants.APP_IS_ENABLED, false);
        long exitAt = defaultPrefs.getLong(Constants.PREF_SCHEDULED_EXIT_AT, 0L);

        btnEnableSleep.setEnabled(!sleepActive);
        btnDisableSleep.setEnabled(sleepActive);
        sleepStatusText.setActivated(sleepActive);

        if (!sleepActive) {
            sleepStatusText.setText(R.string.sleep_status_inactive);
        } else if (scheduleEnabled && exitAt > 0L) {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.getDefault());
            sleepStatusText.setText(getString(R.string.sleep_status_active_scheduled, sdf.format(new Date(exitAt))));
        } else {
            sleepStatusText.setText(R.string.sleep_status_active_manual);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (defaultPrefs != null) {
            defaultPrefs.registerOnSharedPreferenceChangeListener(sleepPrefListener);
        }
        updateSleepControlUi();
        if (!batteryRequestShown) {
            batteryRequestShown = true;
            ensureBatteryExemption();
        }
    }

    @Override
    protected void onPause() {
        if (defaultPrefs != null) {
            defaultPrefs.unregisterOnSharedPreferenceChangeListener(sleepPrefListener);
        }
        super.onPause();
    }

    // Ask the system to exempt Advance Sleep from battery optimization (Unrestricted).
    private void ensureBatteryExemption() {
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (powerManager == null || powerManager.isIgnoringBatteryOptimizations(getPackageName())) {
            return;
        }

        try {
            Intent intent = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Battery optimization request failed, opening settings instead", e);
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                // Battery optimization settings are unavailable on this device.
            }
        }
    }

    private void displayToast(String message) {
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
    }

    @Override
    public boolean onCreateOptionsMenu (Menu menu) {
        getMenuInflater().inflate(R.menu.settings, menu);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.menu_settings) {
            Intent settingsIntent = new Intent(MainActivity.this, SettingsActivity.class);
            startActivity(settingsIntent);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onStop() {
        super.onStop();
        saveClocks();
    }

    private void saveClocks() {
        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        SharedPreferences.Editor editor = settings.edit();
        final TextView editEnableSleep = (TextView) findViewById(R.id.editEnableSleep);
        final TextView editDisableSleep = (TextView) findViewById(R.id.editDisableSleep);
        editor.putString(Constants.ENABLE_SLEEP_TIME, editEnableSleep.getText().toString());
        editor.putString(Constants.DISABLE_SLEEP_TIME, editDisableSleep.getText().toString());
        editor.apply();
    }
}

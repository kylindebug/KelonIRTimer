package cn.kylins.kelonirtimer;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class AlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_TRIGGER_AC = "cn.kylins.kelonirtimer.TRIGGER_AC";
    public static final String EXTRA_IS_TEST = "is_test";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        final SharedPreferences prefs = context.getSharedPreferences("kelon_prefs", Context.MODE_PRIVATE);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            if (prefs.getBoolean("timer_enabled", false)) {
                scheduleDailyAlarm(context, prefs.getInt("timer_hour", 7), prefs.getInt("timer_minute", 0));
            }
            return;
        }

        final boolean isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false);
        // Reschedule next day immediately before async work so the daily chain never breaks
        if (!isTest && prefs.getBoolean("timer_enabled", false)) {
            scheduleDailyAlarm(context, prefs.getInt("timer_hour", 7), prefs.getInt("timer_minute", 0));
        }

        final PendingResult pendingResult = goAsync();
        final Context appCtx = context.getApplicationContext();

        new Thread(() -> {
            PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock cpuWl = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "KelonIRTimer:CpuWakeLock");
            @SuppressWarnings("deprecation")
            PowerManager.WakeLock screenWl = pm.newWakeLock(
                    PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "KelonIRTimer:ScreenWakeLock");
            cpuWl.acquire(12_000L);
            try {
                // Briefly wake display/USB OTG 5V rail so cold USB dongle gets full power
                screenWl.acquire(8_000L);
            } catch (Exception ignored) {}

            try {
                // Give USB OTG bus 400ms to resume cleanly after screen/device wakeup
                try { Thread.sleep(400); } catch (InterruptedException ignored) {}

                KelonIrProtocol.AcState st = new KelonIrProtocol.AcState();
                st.powerOn = true;
                st.mode = prefs.getInt("ac_mode", KelonIrProtocol.MODE_HEAT);
                st.tempHalfSteps = prefs.getInt("ac_temp_half", 32);
                st.fan = prefs.getInt("ac_fan", KelonIrProtocol.FAN_AUTO);
                st.swingVIdx = prefs.getInt("ac_swing_v", 0);
                st.swingH = prefs.getBoolean("ac_swing_h", false);
                st.superMode = prefs.getBoolean("ac_super", false);
                st.displayOn = prefs.getBoolean("ac_display", true);
                st.lastKey = st.superMode ? KelonIrProtocol.KEY_SUPER : KelonIrProtocol.KEY_POWER;

                byte[] frame = KelonIrProtocol.buildKelon23Bytes(st);
                int[] pulses = KelonIrProtocol.encodeKelon23Pulses(frame);

                // Send 3 idempotent ON bursts spaced by 1.2s:
                // Burst #1 wakes dongle from overnight USB suspend; Bursts #2 & #3 guarantee AC reception.
                int okCount = 0;
                String lastRes = "";
                for (int attempt = 1; attempt <= 3; attempt++) {
                    lastRes = TiqiaaIrDriver.sendPulses(appCtx, pulses);
                    if (lastRes.startsWith("发送成功")) okCount++;
                    if (attempt < 3) {
                        try { Thread.sleep(1200); } catch (InterruptedException ignored) {}
                    }
                }

                String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                prefs.edit().putString("last_alarm_log",
                        String.format(Locale.US, "[%s] 定时开机 (%.1f°C): 连发 %d/3 成功 (%s)",
                                ts, st.getTempC(), okCount, lastRes)).commit();
            } finally {
                try { if (screenWl.isHeld()) screenWl.release(); } catch (Exception ignored) {}
                try { if (cpuWl.isHeld()) cpuWl.release(); } catch (Exception ignored) {}
                pendingResult.finish();
            }
        }).start();
    }

    public static long scheduleDailyAlarm(Context context, int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        scheduleAt(context, cal.getTimeInMillis(), false);
        return cal.getTimeInMillis();
    }

    public static void scheduleTestAlarm(Context context, int delaySeconds) {
        scheduleAt(context, System.currentTimeMillis() + delaySeconds * 1000L, true);
    }

    private static void scheduleAt(Context context, long triggerAtMillis, boolean isTest) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(context, AlarmReceiver.class);
        i.setAction(ACTION_TRIGGER_AC);
        i.putExtra(EXTRA_IS_TEST, isTest);
        PendingIntent operationPi = PendingIntent.getBroadcast(
                context,
                isTest ? 1002 : 1001,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent showIntent = new Intent(context, MainActivity.class);
        PendingIntent showPi = PendingIntent.getActivity(
                context,
                1000,
                showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        // Use setAlarmClock for highest-priority wakeup exemption from Samsung Freecess / Doze
        AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(triggerAtMillis, showPi);
        am.setAlarmClock(clockInfo, operationPi);
    }

    public static void cancelDailyAlarm(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(context, AlarmReceiver.class);
        i.setAction(ACTION_TRIGGER_AC);
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                1001,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        am.cancel(pi);
    }
}

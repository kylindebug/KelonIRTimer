package cn.kylins.kelonirtimer;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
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
        SharedPreferences prefs = context.getSharedPreferences("kelon_prefs", Context.MODE_PRIVATE);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            if (prefs.getBoolean("timer_enabled", false)) {
                scheduleDailyAlarm(context, prefs.getInt("timer_hour", 7), prefs.getInt("timer_minute", 0));
            }
            return;
        }

        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KelonIRTimer:SendWakeLock");
        wl.acquire(15_000L);
        try {
            KelonIrProtocol.AcState st = new KelonIrProtocol.AcState();
            st.powerOn = true;
            st.mode = prefs.getInt("ac_mode", KelonIrProtocol.MODE_HEAT);
            st.tempHalfSteps = prefs.getInt("ac_temp_half", 24); // default 28.0°C
            st.fan = prefs.getInt("ac_fan", KelonIrProtocol.FAN_AUTO);
            st.swingVIdx = prefs.getInt("ac_swing_v", 0); // 0x92 朝下吹
            st.swingH = prefs.getBoolean("ac_swing_h", false);
            st.superMode = prefs.getBoolean("ac_super", false);
            st.lastKey = st.superMode ? KelonIrProtocol.KEY_SUPER : KelonIrProtocol.KEY_POWER;

            byte[] frame = KelonIrProtocol.buildKelon23Bytes(st);
            int[] pulses = KelonIrProtocol.encodeKelon23Pulses(frame);
            String result = TiqiaaIrDriver.sendPulses(context, pulses);

            String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
            prefs.edit().putString("last_alarm_log",
                    String.format(Locale.US, "[%s] 定时开机 (%.1f°C): %s", ts, st.getTempC(), result)).apply();

            boolean isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false);
            if (!isTest && prefs.getBoolean("timer_enabled", false)) {
                scheduleDailyAlarm(context, prefs.getInt("timer_hour", 7), prefs.getInt("timer_minute", 0));
            }
        } finally {
            if (wl.isHeld()) wl.release();
        }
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
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                isTest ? 1002 : 1001,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
        }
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

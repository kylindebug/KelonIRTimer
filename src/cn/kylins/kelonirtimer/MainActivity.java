package cn.kylins.kelonirtimer;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String ACTION_USB_PERMISSION = "cn.kylins.kelonirtimer.USB_PERMISSION";

    private TextView tvUsbBadge;
    private LinearLayout heroCard;
    private TextView tvHeroMode;
    private TextView tvHeroTemp;
    private TextView tvHeroSub;
    private TextView btnPowerOn;
    private TextView btnPowerOff;
    private TextView[] modeChips;
    private TextView[] fanChips;
    private TextView[] swingVChips;
    private TextView btnSwingH;
    private TextView btnSuper;
    private TextView btnDisplay;
    private TextView tvTimerBadge;
    private TextView tvTimerTime;
    private TextView btnToggleTimer;
    private TextView tvFeedback;

    private SharedPreferences prefs;
    private final KelonIrProtocol.AcState state = new KelonIrProtocol.AcState();

    private static final String[] MODE_NAMES = {"制热", "AI", "制冷", "除湿", "送风"};
    private static final String[] FAN_NAMES = {"自动", "静音", "1档", "2档", "3档", "超强"};
    private static final String[] SWING_V_LABELS = {"朝下吹", "扫风", "角度1", "角度3", "角度4"};

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ACTION_USB_PERMISSION.equals(intent.getAction())) {
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                setFeedback(granted ? "USB 红外模块已授权" : "USB 权限被拒绝");
                refreshUsbStatus();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("kelon_prefs", MODE_PRIVATE);
        loadState();

        getWindow().setStatusBarColor(Color.parseColor("#F4F6FA"));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F4F6FA"));
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(40), dp(18), dp(28));
        scroll.addView(root);
        setContentView(scroll);

        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = dp(24), bottom = dp(24);
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                top = sys.top + dp(12);
                bottom = sys.bottom + dp(20);
            }
            root.setPadding(dp(18), top, dp(18), bottom);
            return insets;
        });

        // 1. Top Header Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), 0, dp(4), dp(14));

        TextView tvAppTitle = new TextView(this);
        tvAppTitle.setText("科龙空调");
        tvAppTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        tvAppTitle.setTypeface(null, Typeface.BOLD);
        tvAppTitle.setTextColor(Color.parseColor("#0F172A"));
        tvAppTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        topBar.addView(tvAppTitle);

        tvUsbBadge = new TextView(this);
        tvUsbBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvUsbBadge.setTypeface(null, Typeface.BOLD);
        tvUsbBadge.setPadding(dp(12), dp(6), dp(12), dp(6));
        tvUsbBadge.setOnClickListener(v -> requestUsbPermission());
        topBar.addView(tvUsbBadge);
        root.addView(topBar);

        // 2. Hero AC Status Card
        heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(dp(20), dp(20), dp(20), dp(20));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        heroLp.bottomMargin = dp(14);
        heroCard.setLayoutParams(heroLp);

        tvHeroMode = new TextView(this);
        tvHeroMode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvHeroMode.setTextColor(Color.parseColor("#E0FFFFFF"));
        tvHeroMode.setGravity(Gravity.CENTER);
        heroCard.addView(tvHeroMode);

        LinearLayout tempControlRow = new LinearLayout(this);
        tempControlRow.setOrientation(LinearLayout.HORIZONTAL);
        tempControlRow.setGravity(Gravity.CENTER);
        tempControlRow.setPadding(0, dp(10), 0, dp(10));

        TextView btnMinus = makeCircleBtn("−", v -> {
            state.powerOn = true;
            state.superMode = false;
            state.tempHalfSteps = Math.max(0, state.tempHalfSteps - 1);
            state.lastKey = KelonIrProtocol.KEY_TEMP;
            sendCurrentState("降温");
        });
        tvHeroTemp = new TextView(this);
        tvHeroTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 52);
        tvHeroTemp.setTypeface(null, Typeface.BOLD);
        tvHeroTemp.setTextColor(Color.WHITE);
        tvHeroTemp.setGravity(Gravity.CENTER);
        tvHeroTemp.setPadding(dp(26), 0, dp(26), 0);

        TextView btnPlus = makeCircleBtn("+", v -> {
            state.powerOn = true;
            state.superMode = false;
            state.tempHalfSteps = Math.min(32, state.tempHalfSteps + 1);
            state.lastKey = KelonIrProtocol.KEY_TEMP;
            sendCurrentState("升温");
        });

        tempControlRow.addView(btnMinus);
        tempControlRow.addView(tvHeroTemp);
        tempControlRow.addView(btnPlus);
        heroCard.addView(tempControlRow);

        tvHeroSub = new TextView(this);
        tvHeroSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvHeroSub.setTextColor(Color.parseColor("#E6FFFFFF"));
        tvHeroSub.setGravity(Gravity.CENTER);
        heroCard.addView(tvHeroSub);
        root.addView(heroCard);

        // 3. Power On / Off Row
        LinearLayout pwrRow = new LinearLayout(this);
        pwrRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pwrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pwrLp.bottomMargin = dp(14);
        pwrRow.setLayoutParams(pwrLp);

        btnPowerOn = makePrimaryBtn("开机", "#10B981", Color.WHITE, v -> {
            state.powerOn = true;
            state.lastKey = KelonIrProtocol.KEY_POWER;
            sendCurrentState("开机");
        });
        LinearLayout.LayoutParams onLp = new LinearLayout.LayoutParams(0, dp(50), 1);
        onLp.rightMargin = dp(6);
        btnPowerOn.setLayoutParams(onLp);

        btnPowerOff = makePrimaryBtn("关机", "#FFFFFF", "#EF4444", v -> {
            state.powerOn = false;
            state.superMode = false;
            state.lastKey = KelonIrProtocol.KEY_POWER;
            sendCurrentState("关机");
        });
        LinearLayout.LayoutParams offLp = new LinearLayout.LayoutParams(0, dp(50), 1);
        offLp.leftMargin = dp(6);
        btnPowerOff.setLayoutParams(offLp);

        pwrRow.addView(btnPowerOn);
        pwrRow.addView(btnPowerOff);
        root.addView(pwrRow);

        // 4. Mode Card
        LinearLayout modeCard = makeCard();
        modeCard.addView(makeSectionTitle("运行模式"));
        LinearLayout modeRow = makeRow();
        modeChips = new TextView[MODE_NAMES.length];
        for (int i = 0; i < MODE_NAMES.length; i++) {
            final int idx = i;
            modeChips[i] = makeChip(MODE_NAMES[i], v -> {
                state.powerOn = true;
                state.superMode = false;
                state.mode = idx;
                state.lastKey = KelonIrProtocol.KEY_MODE;
                sendCurrentState("模式:" + MODE_NAMES[idx]);
            });
            modeRow.addView(modeChips[i]);
        }
        modeCard.addView(modeRow);
        root.addView(modeCard);

        // 5. Fan Speed Card (2 rows of 3 chips)
        LinearLayout fanCard = makeCard();
        fanCard.addView(makeSectionTitle("风速档位"));
        fanChips = new TextView[FAN_NAMES.length];
        LinearLayout fanRow1 = makeRow();
        LinearLayout fanRow2 = makeRow();
        for (int i = 0; i < FAN_NAMES.length; i++) {
            final int idx = i;
            fanChips[i] = makeChip(FAN_NAMES[i], v -> {
                state.powerOn = true;
                state.superMode = false;
                state.fan = idx;
                state.lastKey = KelonIrProtocol.KEY_FAN;
                sendCurrentState("风速:" + FAN_NAMES[idx]);
            });
            if (i < 3) fanRow1.addView(fanChips[i]);
            else fanRow2.addView(fanChips[i]);
        }
        fanCard.addView(fanRow1);
        fanCard.addView(fanRow2);
        root.addView(fanCard);

        // 6. Swing & Features Card
        LinearLayout swingCard = makeCard();
        swingCard.addView(makeSectionTitle("上下风向"));
        LinearLayout swingVRow = makeRow();
        swingVChips = new TextView[SWING_V_LABELS.length];
        for (int i = 0; i < SWING_V_LABELS.length; i++) {
            final int idx = i;
            swingVChips[i] = makeChip(SWING_V_LABELS[i], v -> {
                state.powerOn = true;
                state.superMode = false;
                state.swingVIdx = idx;
                state.lastKey = KelonIrProtocol.KEY_SWING_V;
                sendCurrentState("风向:" + SWING_V_LABELS[idx]);
            });
            swingVRow.addView(swingVChips[i]);
        }
        swingCard.addView(swingVRow);

        swingCard.addView(makeSectionTitle("快捷功能"));
        LinearLayout featRow = makeRow();
        btnSwingH = makeChip("左右风", v -> {
            state.powerOn = true;
            state.swingH = !state.swingH;
            state.lastKey = KelonIrProtocol.KEY_SWING_H;
            sendCurrentState(state.swingH ? "左右风:开" : "左右风:关");
        });
        btnSuper = makeChip("速冷热", v -> {
            state.powerOn = true;
            state.superMode = !state.superMode;
            state.lastKey = KelonIrProtocol.KEY_SUPER;
            sendCurrentState(state.superMode ? "速冷热:开" : "速冷热:关");
        });
        btnDisplay = makeChip("屏显 · 开", v -> {
            state.displayOn = !state.displayOn;
            state.lastKey = KelonIrProtocol.KEY_DISPLAY;
            sendCurrentState(state.displayOn ? "屏显:开" : "屏显:关");
        });
        featRow.addView(btnSwingH);
        featRow.addView(btnSuper);
        featRow.addView(btnDisplay);
        swingCard.addView(featRow);
        root.addView(swingCard);

        // 7. Morning Timer Card
        LinearLayout timerCard = makeCard();
        LinearLayout timerHead = new LinearLayout(this);
        timerHead.setOrientation(LinearLayout.HORIZONTAL);
        timerHead.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTimerTitle = makeSectionTitle("早上定时开机");
        tvTimerTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        timerHead.addView(tvTimerTitle);

        tvTimerBadge = new TextView(this);
        tvTimerBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvTimerBadge.setTypeface(null, Typeface.BOLD);
        tvTimerBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        timerHead.addView(tvTimerBadge);
        timerCard.addView(timerHead);

        LinearLayout timerBody = new LinearLayout(this);
        timerBody.setOrientation(LinearLayout.HORIZONTAL);
        timerBody.setGravity(Gravity.CENTER_VERTICAL);
        timerBody.setPadding(0, dp(8), 0, dp(10));

        tvTimerTime = new TextView(this);
        tvTimerTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        tvTimerTime.setTypeface(null, Typeface.BOLD);
        tvTimerTime.setTextColor(Color.parseColor("#0F172A"));
        tvTimerTime.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        tvTimerTime.setOnClickListener(v -> openTimePicker());
        timerBody.addView(tvTimerTime);

        TextView btnPickTime = makeChip("修改时间", v -> openTimePicker());
        btnPickTime.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)));
        btnPickTime.setPadding(dp(14), 0, dp(14), 0);
        timerBody.addView(btnPickTime);
        timerCard.addView(timerBody);

        LinearLayout timerActions = makeRow();
        btnToggleTimer = makePrimaryBtn("开启每日定时", "#2563EB", Color.WHITE, v -> toggleDailyTimer());
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, dp(44), 2);
        t1.rightMargin = dp(6);
        btnToggleTimer.setLayoutParams(t1);

        TextView btnTest15s = makePrimaryBtn("15秒锁屏测试", "#F1F5F9", "#334155", v -> {
            saveState();
            AlarmReceiver.scheduleTestAlarm(this, 15);
            setFeedback("已设定 15 秒后触发，请立即按电源键锁屏对准空调测试");
        });
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, dp(44), 1);
        t2.leftMargin = dp(6);
        btnTest15s.setLayoutParams(t2);

        timerActions.addView(btnToggleTimer);
        timerActions.addView(btnTest15s);
        timerCard.addView(timerActions);
        root.addView(timerCard);

        // 8. Clean single-line feedback pill (tap to capture 1 IR frame for diagnostics)
        tvFeedback = new TextView(this);
        tvFeedback.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvFeedback.setTextColor(Color.parseColor("#64748B"));
        tvFeedback.setGravity(Gravity.CENTER);
        tvFeedback.setPadding(dp(12), dp(6), dp(12), dp(4));
        tvFeedback.setText("已就绪 · 科龙 23 字节原装协议");
        tvFeedback.setOnClickListener(v -> captureOneDiagnosticFrame());
        root.addView(tvFeedback);

        IntentFilter filter = new IntentFilter(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, filter, RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbReceiver, filter);
        }

        refreshAllUi();
        if (prefs.getBoolean("timer_enabled", false)) {
            AlarmReceiver.scheduleDailyAlarm(this, prefs.getInt("timer_hour", 7), prefs.getInt("timer_minute", 0));
        }
        String lastAlarm = prefs.getString("last_alarm_log", "");
        if (!lastAlarm.isEmpty()) setFeedback(lastAlarm);

        UsbManager usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
        UsbDevice device = TiqiaaIrDriver.findDevice(usbManager);
        if (device != null && !usbManager.hasPermission(device)) {
            requestUsbPermission();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(usbReceiver); } catch (Exception ignored) {}
    }

    private void openTimePicker() {
        int h = prefs.getInt("timer_hour", 7);
        int m = prefs.getInt("timer_minute", 0);
        new TimePickerDialog(this, (view, hourOfDay, minute) -> {
            prefs.edit().putInt("timer_hour", hourOfDay).putInt("timer_minute", minute).apply();
            if (prefs.getBoolean("timer_enabled", false)) {
                saveState();
                long nextMs = AlarmReceiver.scheduleDailyAlarm(this, hourOfDay, minute);
                String nextStr = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(nextMs));
                setFeedback("定时时间已更新，下次触发: " + nextStr);
            }
            refreshTimerUi();
        }, h, m, true).show();
    }

    private void toggleDailyTimer() {
        boolean enabled = prefs.getBoolean("timer_enabled", false);
        if (enabled) {
            prefs.edit().putBoolean("timer_enabled", false).apply();
            AlarmReceiver.cancelDailyAlarm(this);
            setFeedback("已取消每日定时开机");
        } else {
            saveState();
            int h = prefs.getInt("timer_hour", 7);
            int m = prefs.getInt("timer_minute", 0);
            prefs.edit().putBoolean("timer_enabled", true).apply();
            long nextMs = AlarmReceiver.scheduleDailyAlarm(this, h, m);
            String nextStr = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(nextMs));
            setFeedback("已开启每日定时，下次触发: " + nextStr);
        }
        refreshTimerUi();
    }

    private void sendCurrentState(String actionName) {
        saveState();
        refreshAllUi();
        byte[] frame = KelonIrProtocol.buildKelon23Bytes(state);
        new Thread(() -> {
            int[] pulses = KelonIrProtocol.encodeKelon23Pulses(frame);
            String res = TiqiaaIrDriver.sendPulses(this, pulses);
            boolean ok = res.startsWith("发送成功");
            runOnUiThread(() -> setFeedback((ok ? "✓ " : "✗ ") + actionName + " · " + (ok ? "已发送" : res)));
        }).start();
    }

    private void refreshAllUi() {
        refreshUsbStatus();
        refreshHeroCard();
        refreshChips();
        refreshTimerUi();
    }

    private void refreshHeroCard() {
        int c1, c2;
        if (!state.powerOn) {
            c1 = Color.parseColor("#475569");
            c2 = Color.parseColor("#334155");
        } else {
            switch (state.mode) {
                case KelonIrProtocol.MODE_HEAT: c1 = Color.parseColor("#FB923C"); c2 = Color.parseColor("#EA580C"); break;
                case KelonIrProtocol.MODE_COOL: c1 = Color.parseColor("#38BDF8"); c2 = Color.parseColor("#2563EB"); break;
                case KelonIrProtocol.MODE_AI:   c1 = Color.parseColor("#818CF8"); c2 = Color.parseColor("#4F46E5"); break;
                case KelonIrProtocol.MODE_DRY:  c1 = Color.parseColor("#2DD4BF"); c2 = Color.parseColor("#0D9488"); break;
                case KelonIrProtocol.MODE_FAN:
                default:                        c1 = Color.parseColor("#34D399"); c2 = Color.parseColor("#059669"); break;
            }
        }
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        bg.setCornerRadius(dp(22));
        heroCard.setBackground(bg);

        String pwrLabel = state.powerOn ? (state.superMode ? MODE_NAMES[state.mode] + " · 速冷热" : MODE_NAMES[state.mode] + "运行中") : "已关机";
        tvHeroMode.setText(pwrLabel);
        tvHeroTemp.setText(String.format(Locale.US, "%.1f°", state.getTempC()));
        tvHeroSub.setText("风速 " + FAN_NAMES[state.fan] + "  ·  " + SWING_V_LABELS[state.swingVIdx]
                + (state.swingH ? "  ·  左右扫风" : "")
                + (state.displayOn ? "" : "  ·  屏显关"));
    }

    private void refreshChips() {
        int accent = getModeAccentColor();
        for (int i = 0; i < modeChips.length; i++) {
            styleChip(modeChips[i], i == state.mode, accent);
        }
        for (int i = 0; i < fanChips.length; i++) {
            styleChip(fanChips[i], i == state.fan, accent);
        }
        for (int i = 0; i < swingVChips.length; i++) {
            styleChip(swingVChips[i], i == state.swingVIdx, accent);
        }
        btnSwingH.setText(state.swingH ? "左右风 · 开" : "左右风");
        styleChip(btnSwingH, state.swingH, accent);
        btnSuper.setText(state.superMode ? "速冷热 · 开" : "速冷热");
        styleChip(btnSuper, state.superMode, accent);
        btnDisplay.setText(state.displayOn ? "屏显 · 开" : "屏显 · 关");
        styleChip(btnDisplay, state.displayOn, accent);
    }

    private void refreshTimerUi() {
        boolean enabled = prefs.getBoolean("timer_enabled", false);
        int h = prefs.getInt("timer_hour", 7);
        int m = prefs.getInt("timer_minute", 0);
        tvTimerTime.setText(String.format(Locale.US, "%02d:%02d", h, m));

        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(12));
        if (enabled) {
            badgeBg.setColor(Color.parseColor("#DCFCE7"));
            tvTimerBadge.setText("已开启 · 每日");
            tvTimerBadge.setTextColor(Color.parseColor("#15803D"));
            btnToggleTimer.setText("取消每日定时");
            setRoundedBg(btnToggleTimer, Color.parseColor("#FEE2E2"), dp(14));
            btnToggleTimer.setTextColor(Color.parseColor("#DC2626"));
        } else {
            badgeBg.setColor(Color.parseColor("#F1F5F9"));
            tvTimerBadge.setText("未开启");
            tvTimerBadge.setTextColor(Color.parseColor("#64748B"));
            btnToggleTimer.setText("开启每日定时");
            setRoundedBg(btnToggleTimer, Color.parseColor("#2563EB"), dp(14));
            btnToggleTimer.setTextColor(Color.WHITE);
        }
        tvTimerBadge.setBackground(badgeBg);
    }

    private void refreshUsbStatus() {
        UsbManager usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
        UsbDevice device = TiqiaaIrDriver.findDevice(usbManager);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        if (device == null) {
            bg.setColor(Color.parseColor("#FEE2E2"));
            tvUsbBadge.setText("● 未插红外模块");
            tvUsbBadge.setTextColor(Color.parseColor("#DC2626"));
        } else if (usbManager.hasPermission(device)) {
            bg.setColor(Color.parseColor("#DCFCE7"));
            tvUsbBadge.setText("● 红外已就绪");
            tvUsbBadge.setTextColor(Color.parseColor("#15803D"));
        } else {
            bg.setColor(Color.parseColor("#FEF3C7"));
            tvUsbBadge.setText("● 点击授权USB");
            tvUsbBadge.setTextColor(Color.parseColor("#B45309"));
        }
        tvUsbBadge.setBackground(bg);
    }

    private int getModeAccentColor() {
        switch (state.mode) {
            case KelonIrProtocol.MODE_HEAT: return Color.parseColor("#EA580C");
            case KelonIrProtocol.MODE_COOL: return Color.parseColor("#2563EB");
            case KelonIrProtocol.MODE_AI:   return Color.parseColor("#4F46E5");
            case KelonIrProtocol.MODE_DRY:  return Color.parseColor("#0D9488");
            case KelonIrProtocol.MODE_FAN:  return Color.parseColor("#059669");
            default:                        return Color.parseColor("#2563EB");
        }
    }

    private void loadState() {
        state.mode = prefs.getInt("ac_mode", KelonIrProtocol.MODE_HEAT);
        state.tempHalfSteps = prefs.getInt("ac_temp_half", 32);
        state.fan = prefs.getInt("ac_fan", KelonIrProtocol.FAN_AUTO);
        state.swingVIdx = prefs.getInt("ac_swing_v", 0);
        state.swingH = prefs.getBoolean("ac_swing_h", false);
        state.superMode = prefs.getBoolean("ac_super", false);
        state.displayOn = prefs.getBoolean("ac_display", true);
    }

    private void saveState() {
        prefs.edit()
                .putInt("ac_mode", state.mode)
                .putInt("ac_temp_half", state.tempHalfSteps)
                .putInt("ac_fan", state.fan)
                .putInt("ac_swing_v", state.swingVIdx)
                .putBoolean("ac_swing_h", state.swingH)
                .putBoolean("ac_super", state.superMode)
                .putBoolean("ac_display", state.displayOn)
                .apply();
    }

    private void requestUsbPermission() {
        try {
            UsbManager usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
            UsbDevice device = TiqiaaIrDriver.findDevice(usbManager);
            if (device == null) {
                setFeedback("未检测到 Type-C 红外模块");
                refreshUsbStatus();
                return;
            }
            if (usbManager.hasPermission(device)) {
                setFeedback("红外模块已连接并授权");
                refreshUsbStatus();
                return;
            }
            Intent intent = new Intent(ACTION_USB_PERMISSION);
            intent.setPackage(getPackageName());
            PendingIntent pi = PendingIntent.getBroadcast(
                    this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            usbManager.requestPermission(device, pi);
        } catch (Exception e) {
            setFeedback("USB 授权异常: " + e.getMessage());
        }
    }

    private void captureOneDiagnosticFrame() {
        setFeedback("请 8 秒内用原装遥控器对着红外头按一下【屏显】...");
        new Thread(() -> {
            TiqiaaIrDriver.LearnResult res = TiqiaaIrDriver.learnIrSignal(this, 8000);
            if (res.success && res.pulses != null) {
                byte[] b = KelonIrProtocol.decodeKelon23Strict(res.pulses);
                String hex = (b != null) ? KelonIrProtocol.bytesToHex(b) : KelonIrProtocol.tryDecodeKelonHex(res.pulses);
                android.util.Log.i("KELON_DIAG", "CAPTURED: " + hex);
                runOnUiThread(() -> setFeedback("捕获: " + hex));
            } else {
                runOnUiThread(() -> setFeedback(res.message));
            }
        }).start();
    }

    private void setFeedback(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        tvFeedback.setText("[" + ts + "] " + msg);
    }

    // --- UI Builder Helpers ---
    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        setRoundedBg(card, Color.WHITE, dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.parseColor("#64748B"));
        tv.setPadding(dp(2), dp(2), 0, dp(8));
        return tv;
    }

    private LinearLayout makeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(3));
        return row;
    }

    private TextView makeCircleBtn(String symbol, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(symbol);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#33FFFFFF"));
        tv.setBackground(bg);
        tv.setOnClickListener(listener);
        return tv;
    }

    private TextView makePrimaryBtn(String text, String bgHex, int textColor, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(textColor);
        tv.setGravity(Gravity.CENTER);
        setRoundedBg(tv, Color.parseColor(bgHex), dp(16));
        tv.setOnClickListener(listener);
        return tv;
    }

    private TextView makePrimaryBtn(String text, String bgHex, String textHex, View.OnClickListener listener) {
        return makePrimaryBtn(text, bgHex, Color.parseColor(textHex), listener);
    }

    private TextView makeChip(String text, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(listener);
        return tv;
    }

    private void styleChip(TextView chip, boolean active, int accentColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (active) {
            bg.setColor(accentColor);
            chip.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#F1F5F9"));
            chip.setTextColor(Color.parseColor("#334155"));
        }
        chip.setBackground(bg);
    }

    private void setRoundedBg(View v, int color, int radiusPx) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radiusPx);
        v.setBackground(bg);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

package cn.kylins.kelonirtimer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reverse-engineered Kelon New 23-Byte (184-bit) Full-State IR Protocol (Preamble: 60 38 13)
 *
 * Verified from 20 checksum-valid captures of the physical Kelon remote:
 *   - Carrier: 38 kHz, LSB-first, single continuous frame (no 8ms mid-gaps)
 *   - Header:  8900us Mark, 4450us Space
 *   - Bit 0:   544us Mark, 528us Space
 *   - Bit 1:   544us Mark, 1656us Space
 *   - Footer:  544us Mark, 20000us Space
 *   - B0..B2:  60 38 13 (fixed header)
 *   - B3:      Power (bit0) | (Mode << 1) | Flags (0x20=heat/AI default, 0x10=Super)
 *                Mode: 0=Heat, 1=AI, 2=Cool, 3=Dry, 4=Fan
 *   - B4:      Fan speed: FF=Auto, 81=Mute(+B14=40), 8A=1, AD=2, D0=3, E4=Turbo
 *   - B6:      Temperature: round((tempC - 16.0) * 10)  (supports 0.5°C steps: 16.0..32.0°C)
 *   - B7:      0x40 (normal) / 0x43 (AI)
 *   - B8:      0xB4 (ambient temp sensor value, e.g. 18.0°C)
 *   - B9:      0x00 (normal) / 0x20 (AI)
 *   - B11:     0x00 (normal) / 0x40 (Super)
 *   - B14:     0x00 (normal) / 0x40 (Mute fan)
 *   - B15:     0x80 (fixed)
 *   - B16:     Vertical swing / louver: 90=Auto/Swing, 91=Pos1, 92=Down(朝下吹), 94=Pos3, 95=Pos4
 *   - B17:     Horizontal swing: 65=Off, 63=On
 *   - B18:     0x00 (normal) / 0x16 (Dry)
 *   - B19:     Key command ID: 25=Power, 02=Temp, 06=Mode, 43=AI, 11=Fan, 0B=Mute, 07=SwingV, 08=SwingH, 04=Super, 18=Display
 *   - B22:     Checksum = XOR(B3 .. B21)
 */
public class KelonIrProtocol {
    // Modes
    public static final int MODE_HEAT = 0;
    public static final int MODE_AI = 1;
    public static final int MODE_COOL = 2;
    public static final int MODE_DRY = 3;
    public static final int MODE_FAN = 4;

    // Fan speeds
    public static final int FAN_AUTO = 0;
    public static final int FAN_MUTE = 1;
    public static final int FAN_1 = 2;
    public static final int FAN_2 = 3;
    public static final int FAN_3 = 4;
    public static final int FAN_TURBO = 5;

    // Vertical swing presets (B16)
    public static final int[] SWING_V_VALUES = {0x92, 0x90, 0x91, 0x94, 0x95};
    public static final String[] SWING_V_NAMES = {"朝下吹 (92)", "自动扫风 (90)", "角度1 (91)", "角度3 (94)", "角度4 (95)"};

    // Key command IDs (B19)
    public static final int KEY_POWER = 0x25;
    public static final int KEY_TEMP = 0x02;
    public static final int KEY_MODE = 0x06;
    public static final int KEY_AI = 0x43;
    public static final int KEY_FAN = 0x11;
    public static final int KEY_MUTE = 0x0B;
    public static final int KEY_SWING_V = 0x07;
    public static final int KEY_SWING_H = 0x08;
    public static final int KEY_SUPER = 0x04;
    public static final int KEY_DISPLAY = 0x18;

    // Timing constants (microseconds)
    private static final int HDR_MARK = 8900;
    private static final int HDR_SPACE = 4450;
    private static final int BIT_MARK = 544;
    private static final int ONE_SPACE = 1656;
    private static final int ZERO_SPACE = 528;
    private static final int GAP_SPACE = 20000;

    public static class AcState {
        public boolean powerOn = true;
        public int mode = MODE_HEAT;
        public int tempHalfSteps = 32; // tempC = 16.0 + tempHalfSteps * 0.5 (32 => 32.0°C)
        public int fan = FAN_AUTO;
        public int swingVIdx = 0;      // 0 => 0x92 朝下吹
        public boolean swingH = false; // false => 0x65, true => 0x63
        public boolean superMode = false;
        public boolean displayOn = true; // B15: 0x80 = Display ON, 0x00 = Display OFF
        public int lastKey = KEY_POWER;

        public float getTempC() {
            return 16.0f + tempHalfSteps * 0.5f;
        }
    }

    public static byte[] buildKelon23Bytes(AcState st) {
        byte[] b = new byte[23];
        b[0] = (byte) 0x60;
        b[1] = (byte) 0x38;
        b[2] = (byte) 0x13;

        // B3: Mode + Power + Flags
        int b3 = ((st.mode & 0x07) << 1) | (st.powerOn ? 1 : 0);
        if (st.superMode && st.powerOn) {
            b3 |= 0x10;
        } else if (st.mode == MODE_HEAT || st.mode == MODE_AI) {
            b3 |= 0x20;
        }
        b[3] = (byte) b3;

        // B4: Fan speed & B14: Mute flag
        int fanByte;
        if (st.superMode && st.powerOn) {
            fanByte = 0xE4;
        } else {
            switch (st.fan) {
                case FAN_MUTE:  fanByte = 0x81; b[14] = (byte) 0x40; break;
                case FAN_1:     fanByte = 0x8A; break;
                case FAN_2:     fanByte = 0xAD; break;
                case FAN_3:     fanByte = 0xD0; break;
                case FAN_TURBO: fanByte = 0xE4; break;
                case FAN_AUTO:
                default:        fanByte = 0xFF; break;
            }
        }
        b[4] = (byte) fanByte;
        b[5] = 0x00;

        // B6: Temperature = (tempC - 16.0) * 10 = tempHalfSteps * 5
        int clampedSteps = Math.max(0, Math.min(32, st.tempHalfSteps));
        b[6] = (byte) (clampedSteps * 5);

        // B7, B8, B9
        b[7] = (byte) (st.mode == MODE_AI ? 0x43 : 0x40);
        b[8] = (byte) 0xB4;
        b[9] = (byte) (st.mode == MODE_AI ? 0x20 : 0x00);

        // B11: Super flag
        b[11] = (byte) ((st.superMode && st.powerOn) ? 0x40 : 0x00);

        // B15: Display LED (0x80 = ON, 0x00 = OFF)
        b[15] = (byte) (st.displayOn ? 0x80 : 0x00);

        // B16: Vertical swing
        int vIdx = Math.max(0, Math.min(SWING_V_VALUES.length - 1, st.swingVIdx));
        b[16] = (byte) ((st.superMode && st.powerOn) ? 0x90 : SWING_V_VALUES[vIdx]);

        // B17: Horizontal swing
        b[17] = (byte) (st.swingH ? 0x63 : 0x65);

        // B18: Dry mode flag
        b[18] = (byte) (st.mode == MODE_DRY ? 0x16 : 0x00);

        // B19: Key ID
        int key = st.lastKey;
        if (key == KEY_MODE && st.mode == MODE_AI) key = KEY_AI;
        if (key == KEY_FAN && st.fan == FAN_MUTE) key = KEY_MUTE;
        b[19] = (byte) key;

        // B22: XOR(B3 .. B21)
        int xor = 0;
        for (int i = 3; i <= 21; i++) {
            xor ^= (b[i] & 0xFF);
        }
        b[22] = (byte) xor;
        return b;
    }

    public static int[] encodeKelon23Pulses(byte[] b) {
        List<Integer> pulses = new ArrayList<>(376);
        pulses.add(HDR_MARK);
        pulses.add(HDR_SPACE);
        for (int i = 0; i < b.length; i++) {
            int val = b[i] & 0xFF;
            for (int bit = 0; bit < 8; bit++) {
                pulses.add(BIT_MARK);
                pulses.add(((val >> bit) & 1) == 1 ? ONE_SPACE : ZERO_SPACE);
            }
        }
        pulses.add(BIT_MARK);
        pulses.add(GAP_SPACE);

        int[] arr = new int[pulses.size()];
        for (int i = 0; i < pulses.size(); i++) arr[i] = pulses.get(i);
        return arr;
    }

    public static boolean hasValidIrHeader(int[] pulses) {
        if (pulses == null || pulses.length < 60) return false;
        for (int i = 0; i < Math.min(pulses.length - 20, 40); i++) {
            if (pulses[i] >= 4500 && pulses[i] <= 11000 && pulses[i + 1] >= 3000 && pulses[i + 1] <= 5800) {
                return true;
            }
        }
        return false;
    }

    public static byte[] decodeKelon23Strict(int[] pulses) {
        if (pulses == null || pulses.length < 368) return null;
        for (int start = 0; start < pulses.length - 368; start++) {
            if (pulses[start] >= 4500 && pulses[start] <= 11000
                    && pulses[start + 1] >= 3000 && pulses[start + 1] <= 5800) {
                byte[] b = new byte[23];
                int idx = start + 2;
                boolean ok = true;
                for (int byteIdx = 0; byteIdx < 23 && ok; byteIdx++) {
                    int val = 0;
                    for (int bit = 0; bit < 8; bit++) {
                        if (idx + 1 >= pulses.length) { ok = false; break; }
                        int m = pulses[idx];
                        int s = pulses[idx + 1];
                        idx += 2;
                        if (m > 2000 || s > 3000) { ok = false; break; }
                        if (s > 1000) val |= (1 << bit);
                    }
                    b[byteIdx] = (byte) val;
                }
                if (ok && (b[0] & 0xFF) == 0x60 && (b[1] & 0xFF) == 0x38) {
                    int xor = 0;
                    for (int k = 3; k <= 21; k++) xor ^= (b[k] & 0xFF);
                    if (xor == (b[22] & 0xFF)) {
                        return b;
                    }
                }
            }
        }
        return null;
    }

    public static String tryDecodeKelonHex(int[] pulses) {
        if (pulses == null || pulses.length < 10) return "";
        int idx = 0;
        while (idx + 1 < pulses.length && (pulses[idx] < 4500 || pulses[idx + 1] < 3000)) {
            idx += 2;
        }
        if (idx + 1 >= pulses.length) return "";
        idx += 2;
        List<Integer> bits = new ArrayList<>();
        while (idx + 1 < pulses.length) {
            int space = pulses[idx + 1];
            idx += 2;
            if (space > 3000) break;
            bits.add(space > 1000 ? 1 : 0);
        }
        int numBytes = bits.size() / 8;
        StringBuilder sb = new StringBuilder();
        for (int b = 0; b < numBytes; b++) {
            int val = 0;
            for (int bit = 0; bit < 8; bit++) {
                if (bits.get(b * 8 + bit) == 1) val |= (1 << bit);
            }
            if (b > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", val));
        }
        return sb.toString();
    }

    public static String bytesToHex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }
}

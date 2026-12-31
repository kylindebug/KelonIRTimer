package cn.kylins.kelonirtimer;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class TiqiaaIrDriver {
    public static final int VID_TIQIAA = 0x10C4; // 4292
    public static final int VID_ALT = 0x045E;    // 1118
    public static final int PID_TVIEW = 0x8468;  // 33896

    private static final int MAX_USB_FRAG_SIZE = 56;
    private static final int MAX_USB_PACKET_SIZE = 1024;
    private static final byte WRITE_REPORT_ID = 2;
    private static final byte READ_REPORT_ID = 1;

    public static UsbDevice findDevice(UsbManager usbManager) {
        if (usbManager == null) return null;
        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
        for (UsbDevice device : deviceList.values()) {
            if ((device.getVendorId() == VID_TIQIAA || device.getVendorId() == VID_ALT)
                    && device.getProductId() == PID_TVIEW) {
                return device;
            }
        }
        return null;
    }

    /**
     * Persist sequence and packet counters across connections so Tiqiaa firmware never rejects retired sequences.
     */
    private static synchronized byte nextSeq(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("tiqiaa_wire", Context.MODE_PRIVATE);
        int seq = (prefs.getInt("seq", 0) + 1) & 0xFF;
        if (seq == 0) seq = 1;
        prefs.edit().putInt("seq", seq).apply();
        return (byte) seq;
    }

    private static synchronized byte nextPacketIdx(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("tiqiaa_wire", Context.MODE_PRIVATE);
        int idx = prefs.getInt("pkt_idx", 0) + 1;
        if (idx >= 16) idx = 1;
        prefs.edit().putInt("pkt_idx", idx).apply();
        return (byte) idx;
    }

    /**
     * Encode alternating mark/space durations (in microseconds) into Tiqiaa 16us-tick RLE format.
     */
    public static byte[] encodePulses(int[] durationsUs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < durationsUs.length; i++) {
            boolean isOn = (i % 2 == 0);
            int ticks = (durationsUs[i] + 8) >> 4;
            if (ticks <= 0) ticks = 1;
            // Avoid exact multiple of 127 (0x7F), which Tiqiaa firmware treats as continuation
            if (ticks % 127 == 0) ticks -= 1;

            int msb = isOn ? 0x80 : 0x00;
            while (ticks > 127) {
                out.write(msb | 127);
                ticks -= 127;
            }
            out.write(msb | (ticks & 0x7F));
        }
        return out.toByteArray();
    }

    /**
     * Decode Tiqiaa RLE bytes back into alternating mark/space microseconds.
     */
    public static int[] decodeRle(byte[] rle, int offset, int length) {
        if (rle == null || length <= 0 || offset >= rle.length) return new int[0];
        List<Integer> list = new ArrayList<>();
        int end = Math.min(rle.length, offset + length);
        boolean polarity = (rle[offset] & 0x80) != 0;
        int acc = rle[offset] & 0x7F;
        for (int i = offset + 1; i < end; i++) {
            boolean p = (rle[i] & 0x80) != 0;
            int mag = rle[i] & 0x7F;
            if (p == polarity) {
                acc += mag;
            } else {
                if (acc > 0) list.add(Math.max(16, acc * 16));
                polarity = p;
                acc = mag;
            }
        }
        if (acc > 0) list.add(Math.max(16, acc * 16));
        // Trim leading space if capture started on space
        int startIdx = ((rle[offset] & 0x80) != 0) ? 0 : 1;
        if (startIdx >= list.size()) return new int[0];
        int[] res = new int[list.size() - startIdx];
        for (int i = startIdx; i < list.size(); i++) res[i - startIdx] = list.get(i);
        return res;
    }

    public static synchronized String sendPulses(Context context, int[] durationsUs) {
        if (durationsUs == null || durationsUs.length == 0) {
            return "错误: 脉冲数据为空（若选了录制回放，请先录制）";
        }
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null) return "错误: 无法获取 UsbManager";

        UsbDevice device = findDevice(usbManager);
        if (device == null) return "错误: 未检测到 Tiqiaa 红外模块 (10c4:8468)";
        if (!usbManager.hasPermission(device)) return "错误: 尚未授予 USB 权限，请先点击授权";

        UsbInterface usbInterface = device.getInterface(0);
        UsbEndpoint epIn = null;
        UsbEndpoint epOut = null;
        for (int i = 0; i < usbInterface.getEndpointCount(); i++) {
            UsbEndpoint ep = usbInterface.getEndpoint(i);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) epIn = ep;
                else if (ep.getDirection() == UsbConstants.USB_DIR_OUT) epOut = ep;
            }
        }
        if (epIn == null || epOut == null) return "错误: 未找到 Bulk 端点";

        UsbDeviceConnection conn = usbManager.openDevice(device);
        if (conn == null) return "错误: 无法打开 USB 设备连接";

        try {
            if (!conn.claimInterface(usbInterface, true)) {
                return "错误: 无法占用 USB 接口";
            }

            // Drain any stale IN packets before starting
            byte[] drain = new byte[64];
            while (conn.bulkTransfer(epIn, drain, drain.length, 20) > 0) {
                // keep draining
            }

            byte[] irBytes = encodePulses(durationsUs);
            if (irBytes.length + 7 > MAX_USB_PACKET_SIZE) {
                return "错误: 红外脉冲数据过长 (" + irBytes.length + " bytes)";
            }

            // 1. Warmup polls: 3x Idle ('L') + brief settle delay so dongle wakes cleanly from USB Suspend
            for (int p = 0; p < 3; p++) {
                sendCmd(context, conn, epOut, epIn, (byte) 'L', 350);
                if (p == 0) {
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                }
            }
            // 2. Send mode ('S')
            if (!sendCmd(context, conn, epOut, epIn, (byte) 'S', 500)) return "错误: 发送 SendMode 命令失败";
            // 3. Send IR data ('D'), freqId = 0 (38000 Hz), wait up to 2000ms for full emission ACK!
            byte[] pack = new byte[5 + irBytes.length + 2];
            pack[0] = 'S';
            pack[1] = 'T';
            pack[2] = nextSeq(context);
            pack[3] = 'D';
            pack[4] = 0; // 38000 Hz
            System.arraycopy(irBytes, 0, pack, 5, irBytes.length);
            pack[5 + irBytes.length] = 'E';
            pack[6 + irBytes.length] = 'N';

            if (!sendReport2(context, conn, epOut, epIn, pack, 2000)) return "错误: 发送 IR 数据失败";
            // Note: Do NOT immediately send 'L' unless emission ACK already arrived (wait=2000ms ensures completion)
            return "发送成功 (" + durationsUs.length + " 脉冲, " + irBytes.length + " 字节)";
        } finally {
            conn.releaseInterface(usbInterface);
            conn.close();
        }
    }

    public static class LearnResult {
        public final boolean success;
        public final String message;
        public final int[] pulses;
        public final byte[] rawPacket;

        public LearnResult(boolean success, String message, int[] pulses, byte[] rawPacket) {
            this.success = success;
            this.message = message;
            this.pulses = pulses;
            this.rawPacket = rawPacket;
        }
    }

    public static LearnResult learnIrSignal(Context context, int timeoutMs) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null) return new LearnResult(false, "无法获取 UsbManager", null, null);
        UsbDevice device = findDevice(usbManager);
        if (device == null) return new LearnResult(false, "未检测到红外模块", null, null);
        if (!usbManager.hasPermission(device)) return new LearnResult(false, "未授予 USB 权限", null, null);

        UsbInterface usbInterface = device.getInterface(0);
        UsbEndpoint epIn = null;
        UsbEndpoint epOut = null;
        for (int i = 0; i < usbInterface.getEndpointCount(); i++) {
            UsbEndpoint ep = usbInterface.getEndpoint(i);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) epIn = ep;
                else if (ep.getDirection() == UsbConstants.USB_DIR_OUT) epOut = ep;
            }
        }
        if (epIn == null || epOut == null) return new LearnResult(false, "未找到端点", null, null);

        UsbDeviceConnection conn = usbManager.openDevice(device);
        if (conn == null) return new LearnResult(false, "无法打开 USB 连接", null, null);

        try {
            if (!conn.claimInterface(usbInterface, true)) {
                return new LearnResult(false, "无法占用 USB 接口", null, null);
            }
            byte[] drain = new byte[64];
            while (conn.bulkTransfer(epIn, drain, drain.length, 20) > 0) {}

            sendCmd(context, conn, epOut, epIn, (byte) 'L', 400);
            if (!sendCmd(context, conn, epOut, epIn, (byte) 'R', 500)) {
                return new LearnResult(false, "进入接收模式失败", null, null);
            }

            long deadline = System.currentTimeMillis() + timeoutMs;
            ByteArrayOutputStream packetOut = new ByteArrayOutputStream();
            int expectedFrags = 0;
            int lastFrag = 0;
            int curPktIdx = -1;

            byte[] rxBuf = new byte[64];
            while (System.currentTimeMillis() < deadline) {
                int read = conn.bulkTransfer(epIn, rxBuf, rxBuf.length, 250);
                if (read <= 5) continue;
                if (rxBuf[0] != READ_REPORT_ID) continue;

                int fragSizeField = rxBuf[1] & 0xFF;
                int pktIdx = rxBuf[2] & 0xFF;
                int fragCount = rxBuf[3] & 0xFF;
                int fragIdx = rxBuf[4] & 0xFF;
                int payloadLen = Math.min(read - 5, Math.max(0, fragSizeField - 3));
                if (payloadLen <= 0) continue;

                if (fragIdx == 1) {
                    packetOut.reset();
                    curPktIdx = pktIdx;
                    expectedFrags = fragCount;
                    lastFrag = 1;
                    packetOut.write(rxBuf, 5, payloadLen);
                } else if (expectedFrags > 0 && pktIdx == curPktIdx && fragIdx == lastFrag + 1) {
                    lastFrag = fragIdx;
                    packetOut.write(rxBuf, 5, payloadLen);
                } else {
                    expectedFrags = 0;
                    continue;
                }

                if (expectedFrags > 0 && lastFrag == expectedFrags) {
                    byte[] full = packetOut.toByteArray();
                    expectedFrags = 0;
                    if (full.length > 12 && full[0] == 'S' && full[1] == 'T'
                            && full[full.length - 2] == 'E' && full[full.length - 1] == 'N') {
                        byte cmdChar = full[3];
                        int rleStart = (cmdChar == 'D') ? 5 : 4;
                        int rleLen = (full.length - 2) - rleStart;
                        int[] pulses = decodeRle(full, rleStart, rleLen);
                        byte[] strict23 = KelonIrProtocol.decodeKelon23Strict(pulses);
                        if (strict23 != null) {
                            sendCmd(context, conn, epOut, epIn, (byte) 'L', 300);
                            String msg = "校验OK 23B: " + KelonIrProtocol.bytesToHex(strict23);
                            return new LearnResult(true, msg, pulses, full);
                        }
                        // Also accept any frame with a real IR header (5000..10500 / 3500..5500) >= 60 pulses
                        // in case OFF / special keys have a different length or checksum!
                        if (KelonIrProtocol.hasValidIrHeader(pulses)) {
                            sendCmd(context, conn, epOut, epIn, (byte) 'L', 300);
                            String hex = KelonIrProtocol.tryDecodeKelonHex(pulses);
                            String msg = "捕获帧(" + pulses.length + "p): " + hex;
                            return new LearnResult(true, msg, pulses, full);
                        }
                        // Ambient noise packet received: Tiqiaa firmware exits 'R' mode after each packet,
                        // so we MUST re-arm 'R' mode immediately!
                        sendCmd(context, conn, epOut, epIn, (byte) 'R', 300);
                    }
                }
            }
            sendCmd(context, conn, epOut, epIn, (byte) 'L', 300);
            return new LearnResult(false, "超时未收到红外信号", null, null);
        } finally {
            conn.releaseInterface(usbInterface);
            conn.close();
        }
    }

    private static boolean sendCmd(Context context, UsbDeviceConnection conn, UsbEndpoint epOut, UsbEndpoint epIn,
                                   byte cmdType, int replyTimeoutMs) {
        byte[] pack = new byte[]{'S', 'T', nextSeq(context), cmdType, 'E', 'N'};
        return sendReport2(context, conn, epOut, epIn, pack, replyTimeoutMs);
    }

    private static boolean sendReport2(Context context, UsbDeviceConnection conn, UsbEndpoint epOut, UsbEndpoint epIn,
                                       byte[] data, int firstReplyTimeoutMs) {
        int size = data.length;
        int fragCount = (size + MAX_USB_FRAG_SIZE - 1) / MAX_USB_FRAG_SIZE;
        byte pIdx = nextPacketIdx(context);
        int offset = 0;

        for (int fragIdx = 1; fragIdx <= fragCount; fragIdx++) {
            int fragSize = Math.min(MAX_USB_FRAG_SIZE, size - offset);
            byte[] fragBuf = new byte[5 + fragSize];
            fragBuf[0] = WRITE_REPORT_ID;
            fragBuf[1] = (byte) (fragSize + 3);
            fragBuf[2] = pIdx;
            fragBuf[3] = (byte) fragCount;
            fragBuf[4] = (byte) fragIdx;
            System.arraycopy(data, offset, fragBuf, 5, fragSize);

            int written = conn.bulkTransfer(epOut, fragBuf, fragBuf.length, 1000);
            if (written < 0) return false;
            offset += fragSize;
        }

        // Wait for firmware completion ACK so we never cut off an ongoing IR transmission
        byte[] rxBuf = new byte[64];
        int rxFragCount = 1;
        int rxFragIdx = 0;
        while (rxFragIdx < rxFragCount) {
            int timeout = (rxFragIdx == 0) ? firstReplyTimeoutMs : 300;
            int read = conn.bulkTransfer(epIn, rxBuf, rxBuf.length, timeout);
            if (read <= 0) break;
            if (rxFragIdx == 0 && read >= 4 && (rxBuf[3] & 0xFF) > 0) {
                rxFragCount = rxBuf[3] & 0xFF;
            }
            rxFragIdx++;
        }
        return true;
    }
}

package nhom08;

import java.util.TreeMap;

/**
 * Bộ đệm chống rung (Jitter Buffer 100-500ms), sắp xếp gói theo seq và che lỗi mất gói (PLC)
 * Thành viên phụ trách: Nguyễn Minh Đại (2380611090)
 */
public class JitterBuffer {

    public static class PushResult {
        public String status;   // OK, LATE, DUPLICATE, OUT_OF_ORDER, OVERFLOW
        public double jitterMs;
    }

    public static class FrameResult {
        public byte[] pcm;
        public boolean concealed; // true nếu phải dùng PLC (lặp khung / chèn im lặng)
        public boolean waiting;   // true nếu đang nạp đệm ban đầu (chưa primed)
    }

    public static class Stats {
        public int received;
        public int lost;
        public int outOfOrder;
        public int late;
        public int underrun;
        public int overflow;
        public int bufferedMs;
        public double jitterMs;
        public int firstSeq;
        public int highestSeq;

        public double getActualLossPercent() {
            if (highestSeq < firstSeq || firstSeq < 0) {
                return 0.0;
            }
            int expected = (highestSeq - firstSeq) + 1;
            if (expected <= 0) {
                return 0.0;
            }
            int missing = Math.max(0, expected - received);
            return (missing * 100.0) / expected;
        }
    }

    private final TreeMap<Integer, byte[]> queue = new TreeMap<>();
    private int frameMs = Protocol.DEFAULT_FRAME_MS;
    private int targetDelayMs = 250;
    private boolean plcRepeat = true; // true = lặp khung trước, false = chèn im lặng

    private boolean initialized = false;
    private boolean primed = false;
    private int firstSeq = -1;
    private int highestSeq = -1;
    private int nextPlaySeq = 0;

    private int receivedCount = 0;
    private int lostCount = 0;
    private int outOfOrderCount = 0;
    private int lateCount = 0;
    private int underrunCount = 0;
    private int overflowCount = 0;

    private byte[] lastGoodFrame = null;
    private Long lastTransitMs = null;
    private double jitterMs = 0.0;

    public synchronized void configure(int frameMs, int targetDelayMs, boolean plcRepeat) {
        this.frameMs = Math.max(10, frameMs);
        this.targetDelayMs = Math.max(100, Math.min(500, targetDelayMs));
        this.plcRepeat = plcRepeat;
    }

    public synchronized void setTargetDelayMs(int targetDelayMs) {
        this.targetDelayMs = Math.max(100, Math.min(500, targetDelayMs));
    }

    public synchronized void setPlcRepeat(boolean plcRepeat) {
        this.plcRepeat = plcRepeat;
    }

    public synchronized void reset() {
        queue.clear();
        initialized = false;
        primed = false;
        firstSeq = -1;
        highestSeq = -1;
        nextPlaySeq = 0;
        receivedCount = 0;
        lostCount = 0;
        outOfOrderCount = 0;
        lateCount = 0;
        underrunCount = 0;
        overflowCount = 0;
        lastGoodFrame = null;
        lastTransitMs = null;
        jitterMs = 0.0;
    }

    public synchronized PushResult pushPacket(int seq, long sendMs, long recvMs, byte[] payload) {
        PushResult res = new PushResult();

        // Tính Jitter theo chuẩn RFC 3550
        long transit = recvMs - sendMs;
        if (lastTransitMs != null) {
            long d = Math.abs(transit - lastTransitMs);
            jitterMs += (d - jitterMs) / 16.0;
        }
        lastTransitMs = transit;
        res.jitterMs = jitterMs;

        if (!initialized) {
            initialized = true;
            firstSeq = seq;
            highestSeq = seq;
            nextPlaySeq = seq;
            queue.put(seq, payload);
            receivedCount++;
            res.status = "OK";
            return res;
        }

        // Kiểm tra nếu Sender khởi động lại từ đầu (seq nhảy lùi quá xa)
        if (seq < nextPlaySeq - 500) {
            reset();
            return pushPacket(seq, sendMs, recvMs, payload);
        }

        // Gói đến muộn hơn thời điểm đã phát
        if (seq < nextPlaySeq) {
            lateCount++;
            res.status = "LATE";
            return res;
        }

        // Gói trùng lặp
        if (queue.containsKey(seq)) {
            res.status = "DUPLICATE";
            return res;
        }

        boolean isOutOfOrder = (seq < highestSeq);
        if (isOutOfOrder) {
            outOfOrderCount++;
        } else {
            highestSeq = seq;
        }

        queue.put(seq, payload);
        receivedCount++;

        int targetFrames = Math.max(1, targetDelayMs / frameMs);
        if (!primed && queue.size() >= targetFrames) {
            primed = true;
        }

        // Chống tràn bộ đệm khi Sender phát nhanh gấp đôi (TC05 - 2x bitrate)
        int maxFrames = Math.max(targetFrames * 3, 40);
        if (queue.size() > maxFrames) {
            while (queue.size() > targetFrames) {
                Integer dropped = queue.pollFirstEntry().getKey();
                overflowCount++;
                if (dropped >= nextPlaySeq) {
                    nextPlaySeq = dropped + 1;
                }
            }
            res.status = "OVERFLOW";
            return res;
        }

        res.status = isOutOfOrder ? "OUT_OF_ORDER" : "OK";
        return res;
    }

    public synchronized FrameResult pollFrame(int expectedFrameBytes) {
        FrameResult res = new FrameResult();
        if (!initialized || !primed) {
            res.waiting = true;
            res.pcm = new byte[expectedFrameBytes];
            return res;
        }

        if (queue.isEmpty()) {
            underrunCount++;
            primed = false; // Nạp đệm lại một chút khi cạn kiệt (VD: Sender 0.5x hoặc bị kill)
            res.concealed = true;
            res.pcm = applyPLC(expectedFrameBytes);
            return res;
        }

        byte[] frame = queue.remove(nextPlaySeq);
        nextPlaySeq++;

        if (frame != null) {
            lastGoodFrame = frame;
            res.pcm = frame;
            res.concealed = false;
            return res;
        } else {
            // Thiếu đúng gói nextPlaySeq -> ghi nhận mất gói và áp dụng PLC
            lostCount++;
            res.concealed = true;
            res.pcm = applyPLC(expectedFrameBytes);
            return res;
        }
    }

    private byte[] applyPLC(int frameBytes) {
        if (plcRepeat && lastGoodFrame != null && lastGoodFrame.length == frameBytes) {
            // Lặp lại khung tốt gần nhất và giảm nhẹ biên độ (0.85) để đỡ chói tai
            byte[] copy = new byte[frameBytes];
            for (int i = 0; i + 1 < frameBytes; i += 2) {
                // Đọc 16-bit signed little-endian từ lastGoodFrame
                short s = (short) ((lastGoodFrame[i] & 0xFF) | (lastGoodFrame[i + 1] << 8));
                short attenuated = (short) (s * 0.85);
                copy[i] = (byte) (attenuated & 0xFF);
                copy[i + 1] = (byte) ((attenuated >> 8) & 0xFF);
            }
            return copy;
        }
        // Chế độ chèn im lặng (mảng toàn 0)
        return new byte[frameBytes];
    }

    public synchronized int getBufferedMs() {
        return queue.size() * frameMs;
    }

    public synchronized Stats getStats() {
        Stats s = new Stats();
        s.received = receivedCount;
        s.lost = lostCount;
        s.outOfOrder = outOfOrderCount;
        s.late = lateCount;
        s.underrun = underrunCount;
        s.overflow = overflowCount;
        s.bufferedMs = getBufferedMs();
        s.jitterMs = jitterMs;
        s.firstSeq = firstSeq;
        s.highestSeq = highestSeq;
        return s;
    }
}
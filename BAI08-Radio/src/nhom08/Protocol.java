package nhom08;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Đặc tả đóng gói & giải mã giao thức UDP Multicast - Nhóm 08 (BT04: Radio nội bộ)
 * Thành viên phụ trách: Lê Văn Thiên (2380602096)
 */
public class Protocol {

    public static final String MAGIC = "M081";
    public static final byte[] MAGIC_BYTES = MAGIC.getBytes(StandardCharsets.US_ASCII);

    public static final byte TYPE_AUDIO_DATA = 1;
    public static final byte TYPE_AUDIO_META = 2;
    public static final byte TYPE_STAT_REPORT = 3;

    public static final String DEFAULT_GROUP_CH1 = "239.255.8.1";
    public static final String DEFAULT_GROUP_CH2 = "239.255.8.2";
    public static final int DEFAULT_MULTICAST_PORT = 5080;
    public static final int DEFAULT_UNICAST_PORT = 5081;
    public static final int DEFAULT_TTL = 1;

    public static final int DEFAULT_SAMPLE_RATE = 16000;
    public static final int DEFAULT_SAMPLE_BITS = 16;
    public static final int DEFAULT_CHANNELS = 1;
    public static final int DEFAULT_FRAME_MS = 20;

    public static int calcFrameSizeBytes(int sampleRate, int sampleBits, int channels, int frameMs) {
        return (sampleRate * (sampleBits / 8) * channels * frameMs) / 1000;
    }

    public static boolean isValidMagic(byte[] data, int length) {
        if (data == null || length < 5) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            if (data[i] != MAGIC_BYTES[i]) {
                return false;
            }
        }
        return true;
    }

    public static String extractMagic(byte[] data, int length) {
        if (data == null || length < 4) {
            return "<short>";
        }
        return new String(data, 0, 4, StandardCharsets.US_ASCII);
    }

    public static byte getPacketType(byte[] data, int length) {
        if (length < 5) {
            return -1;
        }
        return data[4];
    }

    // ==================== 1. AUDIO_DATA (20 bytes header + payload) ====================
    public static class AudioDataPacket {
        public byte channelId;
        public int seq;
        public long timestamp;
        public byte[] payload;
    }

    public static byte[] encodeAudioData(byte channelId, int seq, long timestamp, byte[] payload, int payloadLen) {
        ByteBuffer bb = ByteBuffer.allocate(20 + payloadLen).order(ByteOrder.BIG_ENDIAN);
        bb.put(MAGIC_BYTES);            // 4 bytes: M081
        bb.put(TYPE_AUDIO_DATA);        // 1 byte : 1
        bb.put(channelId);              // 1 byte : 1 hoặc 2
        bb.putInt(seq);                 // 4 bytes: số thứ tự
        bb.putLong(timestamp);          // 8 bytes: thời điểm gửi (ms)
        bb.putShort((short) payloadLen);// 2 bytes: độ dài payload
        bb.put(payload, 0, payloadLen); // n bytes: PCM
        return bb.array();
    }

    public static AudioDataPacket decodeAudioData(byte[] data, int length) {
        if (length < 20) {
            return null;
        }
        ByteBuffer bb = ByteBuffer.wrap(data, 0, length).order(ByteOrder.BIG_ENDIAN);
        bb.position(5); // bỏ 4 byte magic + 1 byte type
        AudioDataPacket pkt = new AudioDataPacket();
        pkt.channelId = bb.get();
        pkt.seq = bb.getInt();
        pkt.timestamp = bb.getLong();
        int payloadLen = bb.getShort() & 0xFFFF;
        if (20 + payloadLen > length) {
            return null;
        }
        pkt.payload = new byte[payloadLen];
        bb.get(pkt.payload);
        return pkt;
    }

    // ==================== 2. AUDIO_META (17 bytes header + channelName) ====================
    public static class AudioMetaPacket {
        public byte channelId;
        public int sampleRate;
        public int sampleSizeBits;
        public int channels;
        public int frameMs;
        public String channelName;

        @Override
        public String toString() {
            return String.format("Kênh %d (%s): %dHz, %d-bit, %s, %dms/khung",
                    channelId, channelName, sampleRate, sampleSizeBits,
                    channels == 1 ? "Mono" : "Stereo", frameMs);
        }
    }

    public static byte[] encodeMeta(byte channelId, int sampleRate, int sampleSizeBits,
                                    int channels, int frameMs, String channelName) {
        byte[] nameBytes = channelName.getBytes(StandardCharsets.UTF_8);
        ByteBuffer bb = ByteBuffer.allocate(17 + nameBytes.length).order(ByteOrder.BIG_ENDIAN);
        bb.put(MAGIC_BYTES);
        bb.put(TYPE_AUDIO_META);
        bb.put(channelId);
        bb.putInt(sampleRate);
        bb.putShort((short) sampleSizeBits);
        bb.put((byte) channels);
        bb.putShort((short) frameMs);
        bb.putShort((short) nameBytes.length);
        bb.put(nameBytes);
        return bb.array();
    }

    public static AudioMetaPacket decodeMeta(byte[] data, int length) {
        if (length < 17) {
            return null;
        }
        ByteBuffer bb = ByteBuffer.wrap(data, 0, length).order(ByteOrder.BIG_ENDIAN);
        bb.position(5);
        AudioMetaPacket meta = new AudioMetaPacket();
        meta.channelId = bb.get();
        meta.sampleRate = bb.getInt();
        meta.sampleSizeBits = bb.getShort() & 0xFFFF;
        meta.channels = bb.get() & 0xFF;
        meta.frameMs = bb.getShort() & 0xFFFF;
        int nameLen = bb.getShort() & 0xFFFF;
        if (17 + nameLen > length) {
            return null;
        }
        byte[] nameBytes = new byte[nameLen];
        bb.get(nameBytes);
        meta.channelName = new String(nameBytes, StandardCharsets.UTF_8);
        return meta;
    }

    // ==================== 3. STAT_REPORT (Unicast 16 bytes) ====================
    public static class StatReportPacket {
        public byte channelId;
        public int recvCount;
        public int lostCount;
        public int bufferMs;
    }

    public static byte[] encodeStat(byte channelId, int recvCount, int lostCount, int bufferMs) {
        ByteBuffer bb = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN);
        bb.put(MAGIC_BYTES);
        bb.put(TYPE_STAT_REPORT);
        bb.put(channelId);
        bb.putInt(recvCount);
        bb.putInt(lostCount);
        bb.putShort((short) Math.min(bufferMs, Short.MAX_VALUE));
        return bb.array();
    }

    public static StatReportPacket decodeStat(byte[] data, int length) {
        if (length < 16) {
            return null;
        }
        ByteBuffer bb = ByteBuffer.wrap(data, 0, length).order(ByteOrder.BIG_ENDIAN);
        bb.position(5);
        StatReportPacket stat = new StatReportPacket();
        stat.channelId = bb.get();
        stat.recvCount = bb.getInt();
        stat.lostCount = bb.getInt();
        stat.bufferMs = bb.getShort() & 0xFFFF;
        return stat;
    }

    public static byte[] copyPayload(byte[] src) {
        return Arrays.copyOf(src, src.length);
    }
}
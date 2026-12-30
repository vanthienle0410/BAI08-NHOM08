package nhom08;

import javax.sound.sampled.*;
import java.io.IOException;
import java.net.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Bộ thu âm thanh Radio Multicast:
 *  - Tham gia/rời nhóm trên card mạng cụ thể (joinGroup / leaveGroup)
 *  - Tự cấu hình SourceDataLine khi nhận gói AUDIO_META (hỗ trợ vào giữa chừng)
 *  - Tách 2 luồng: ReceiveLoop và PlaybackLoop (qua JitterBuffer + PLC)
 *  - Chuyển kênh 1 <-> 2 không cần khởi động lại; xuất log CSV; gửi Unicast STAT_REPORT
 * Thành viên phụ trách: Nguyễn Minh Đại (2380611090)
 */
public class RadioReceiver {

    private final Consumer<String> logger;
    private final JitterBuffer jitterBuffer = new JitterBuffer();

    private MulticastSocket socket;
    private NetworkInterface nif;
    private InetSocketAddress currentGroupAddr;
    private int multicastPort = Protocol.DEFAULT_MULTICAST_PORT;
    private byte currentChannelId = 1;

    private volatile boolean running = false;
    private Thread recvThread;
    private Thread playThread;
    private ScheduledExecutorService statScheduler;

    private SourceDataLine speaker;
    private volatile boolean audioConfigured = false;
    private int currentSampleRate = Protocol.DEFAULT_SAMPLE_RATE;
    private int currentBits = Protocol.DEFAULT_SAMPLE_BITS;
    private int currentChannels = Protocol.DEFAULT_CHANNELS;
    private int currentFrameMs = Protocol.DEFAULT_FRAME_MS;
    private String currentChannelName = "Chưa nhận AUDIO_META";

    private volatile InetAddress lastSenderIp = null;
    private volatile int badMagicCount = 0;
    private CsvLogger csvLogger;

    public RadioReceiver(Consumer<String> logger) {
        this.logger = logger;
    }

    public JitterBuffer getJitterBuffer() {
        return jitterBuffer;
    }

    public int getBadMagicCount() {
        return badMagicCount;
    }

    public String getCurrentChannelName() {
        return currentChannelName;
    }

    public synchronized void start(NetworkInterface nif, String groupIp, int port,
                                   byte channelId, int jitterMs, boolean plcRepeat, boolean enableCsv) throws IOException {
        stop();
        this.nif = nif;
        this.multicastPort = port;
        this.currentChannelId = channelId;
        this.badMagicCount = 0;
        this.audioConfigured = false;
        this.currentChannelName = "Đang chờ AUDIO_META...";

        jitterBuffer.reset();
        jitterBuffer.configure(Protocol.DEFAULT_FRAME_MS, jitterMs, plcRepeat);

        if (enableCsv) {
            csvLogger = new CsvLogger("radio_ch" + channelId + "_jb" + jitterMs + "ms");
            log("[CSV] Đang ghi log kiểm thử tại: " + csvLogger.getFilePath());
        }

        socket = new MulticastSocket(port);
        socket.setReuseAddress(true);
        InetAddress group = InetAddress.getByName(groupIp);
        currentGroupAddr = new InetSocketAddress(group, port);
        socket.joinGroup(currentGroupAddr, nif);

        running = true;
        log("[RECEIVER] Đã joinGroup(" + groupIp + ":" + port + ") trên card " + nif.getName());

        recvThread = new Thread(this::receiveLoop, "Receiver-UDP-Loop");
        recvThread.setDaemon(true);
        recvThread.start();

        playThread = new Thread(this::playbackLoop, "Receiver-Audio-Play");
        playThread.setDaemon(true);
        playThread.start();

        startStatReporter();
    }

    public synchronized void switchChannel(String newGroupIp, byte newChannelId) throws IOException {
        if (!running || socket == null || socket.isClosed()) {
            return;
        }
        if (currentGroupAddr != null) {
            socket.leaveGroup(currentGroupAddr, nif);
            log("[RECEIVER] Đã leaveGroup(" + currentGroupAddr.getAddress().getHostAddress() + ")");
        }
        jitterBuffer.reset();
        this.currentChannelId = newChannelId;
        this.audioConfigured = false;
        this.currentChannelName = "Đang chờ AUDIO_META kênh " + newChannelId + "...";

        InetAddress newGroup = InetAddress.getByName(newGroupIp);
        currentGroupAddr = new InetSocketAddress(newGroup, multicastPort);
        socket.joinGroup(currentGroupAddr, nif);
        log("[RECEIVER] Đã chuyển sang Kênh " + newChannelId + " -> joinGroup(" + newGroupIp + ":" + multicastPort + ")");
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        while (running && socket != null && !socket.isClosed()) {
            try {
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                socket.receive(dp);
                long recvMs = System.currentTimeMillis();

                // Kiểm tra 4 byte định danh M081
                if (!Protocol.isValidMagic(dp.getData(), dp.getLength())) {
                    badMagicCount++;
                    String bad = Protocol.extractMagic(dp.getData(), dp.getLength());
                    log(String.format("[REJECT #%d] Gói sai định danh ('%s' != 'M081') từ %s – Đã loại bỏ",
                            badMagicCount, bad, dp.getAddress().getHostAddress()));
                    continue;
                }

                lastSenderIp = dp.getAddress();
                byte type = Protocol.getPacketType(dp.getData(), dp.getLength());

                if (type == Protocol.TYPE_AUDIO_META) {
                    Protocol.AudioMetaPacket meta = Protocol.decodeMeta(dp.getData(), dp.getLength());
                    if (meta != null) {
                        handleMeta(meta);
                    }
                } else if (type == Protocol.TYPE_AUDIO_DATA) {
                    Protocol.AudioDataPacket pkt = Protocol.decodeAudioData(dp.getData(), dp.getLength());
                    if (pkt != null) {
                        if (!audioConfigured) {
                            // Nếu gói audio đến trước META vài trăm ms, tự mở sẵn định dạng mặc định
                            openSpeaker(Protocol.DEFAULT_SAMPLE_RATE, Protocol.DEFAULT_SAMPLE_BITS,
                                    Protocol.DEFAULT_CHANNELS, Protocol.DEFAULT_FRAME_MS);
                        }
                        JitterBuffer.PushResult r = jitterBuffer.pushPacket(pkt.seq, pkt.timestamp, recvMs, pkt.payload);
                        if (csvLogger != null) {
                            csvLogger.logPacket(pkt.seq, pkt.timestamp, recvMs, r.jitterMs, r.status);
                        }
                    }
                }
            } catch (IOException e) {
                if (running) {
                    log("[LỖI NHẬN] " + e.getMessage());
                }
            }
        }
    }

    private synchronized void handleMeta(Protocol.AudioMetaPacket meta) {
        this.currentChannelName = meta.channelName;
        boolean formatChanged = !audioConfigured
                || meta.sampleRate != currentSampleRate
                || meta.sampleSizeBits != currentBits
                || meta.channels != currentChannels
                || meta.frameMs != currentFrameMs;

        if (formatChanged) {
            log("[AUDIO_META] Đã nhận cấu hình: " + meta + " -> Tự cấu hình SourceDataLine");
            openSpeaker(meta.sampleRate, meta.sampleSizeBits, meta.channels, meta.frameMs);
        }
    }

    private synchronized void openSpeaker(int sampleRate, int bits, int channels, int frameMs) {
        closeSpeaker();
        this.currentSampleRate = sampleRate;
        this.currentBits = bits;
        this.currentChannels = channels;
        this.currentFrameMs = frameMs;
        this.audioConfigured = true;

        try {
            AudioFormat fmt = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    sampleRate, bits, channels,
                    channels * (bits / 8), sampleRate, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
            if (!AudioSystem.isLineSupported(info)) {
                log("[CẢNH BÁO LOA] Thiết bị không có SourceDataLine (chạy chế độ thu số liệu/CSV).");
                return;
            }
            speaker = (SourceDataLine) AudioSystem.getLine(info);
            int bufBytes = Protocol.calcFrameSizeBytes(sampleRate, bits, channels, frameMs) * 8;
            speaker.open(fmt, bufBytes);
            speaker.start();
            log("[LOA] Đã mở SourceDataLine thành công (" + sampleRate + "Hz, " + bits + "-bit).");
        } catch (Exception e) {
            log("[CẢNH BÁO LOA] Không mở được loa (" + e.getMessage() + ") – Vẫn tiếp tục nhận gói và ghi CSV.");
            speaker = null;
        }
    }

    private void playbackLoop() {
        long nextPlayNs = System.nanoTime();
        while (running) {
            int frameBytes = Protocol.calcFrameSizeBytes(currentSampleRate, currentBits, currentChannels, currentFrameMs);
            long frameNs = currentFrameMs * 1_000_000L;

            JitterBuffer.FrameResult fr = jitterBuffer.pollFrame(frameBytes);
            if (!fr.waiting && speaker != null && speaker.isOpen()) {
                speaker.write(fr.pcm, 0, fr.pcm.length);
            }

            nextPlayNs += frameNs;
            long sleepNs = nextPlayNs - System.nanoTime();
            if (sleepNs > 1_000_000L) {
                try {
                    Thread.sleep(sleepNs / 1_000_000L, (int) (sleepNs % 1_000_000L));
                } catch (InterruptedException e) {
                    break;
                }
            } else if (sleepNs < -200_000_000L) {
                nextPlayNs = System.nanoTime();
            }
        }
    }

    private void startStatReporter() {
        statScheduler = Executors.newSingleThreadScheduledExecutor();
        statScheduler.scheduleAtFixedRate(() -> {
            if (!running || lastSenderIp == null) {
                return;
            }
            try (DatagramSocket ds = new DatagramSocket()) {
                JitterBuffer.Stats st = jitterBuffer.getStats();
                byte[] pkt = Protocol.encodeStat(currentChannelId, st.received, st.lost, st.bufferedMs);
                ds.send(new DatagramPacket(pkt, pkt.length, lastSenderIp, Protocol.DEFAULT_UNICAST_PORT));
            } catch (Exception ignored) {
            }
        }, 5, 5, TimeUnit.SECONDS);
    }

    private synchronized void closeSpeaker() {
        if (speaker != null) {
            try {
                speaker.stop();
                speaker.close();
            } catch (Exception ignored) {
            }
            speaker = null;
        }
    }

    public synchronized void stop() {
        running = false;
        if (statScheduler != null) {
            statScheduler.shutdownNow();
            statScheduler = null;
        }
        if (socket != null && !socket.isClosed()) {
            try {
                if (currentGroupAddr != null && nif != null) {
                    socket.leaveGroup(currentGroupAddr, nif);
                }
            } catch (IOException ignored) {
            }
            socket.close();
        }
        closeSpeaker();
        if (csvLogger != null) {
            csvLogger.close();
            csvLogger = null;
        }
    }

    private void log(String msg) {
        if (logger != null) {
            logger.accept(msg);
        }
    }
}
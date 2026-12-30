package nhom08;

import javax.sound.sampled.*;
import java.io.File;
import java.io.IOException;
import java.net.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Bộ phát âm thanh trực tiếp (Radio Sender):
 *  - Kênh 1 (239.255.8.1:5080): Phát tệp WAV PCM theo khung 20ms, hỗ trợ chỉnh tốc độ 0.5x / 1x / 2x
 *  - Kênh 2 (239.255.8.2:5080): Phát trực tiếp từ Micro (TargetDataLine)
 *  - Gửi định kỳ AUDIO_META mỗi 1 giây và lắng nghe STAT_REPORT Unicast tại cổng 5081
 * Thành viên phụ trách: Lê Văn Thiên (2380602096)
 */
public class RadioSender {

    private final Consumer<String> logger;
    private MulticastSocket multicastSocket;
    private DatagramSocket statSocket;
    private ScheduledExecutorService metaScheduler;

    private NetworkInterface nif;
    private int multicastPort = Protocol.DEFAULT_MULTICAST_PORT;
    private int ttl = Protocol.DEFAULT_TTL;
    private volatile double speedFactor = 1.0;

    private volatile boolean wavRunning = false;
    private volatile boolean micRunning = false;
    private volatile boolean statRunning = false;

    private Thread wavThread;
    private Thread micThread;
    private Thread statThread;

    private InetAddress ch1Group;
    private InetAddress ch2Group;
    private volatile int wavSeq = 0;
    private volatile int micSeq = 0;
    private volatile long totalBytesSent = 0;

    private final AudioFormat pcmFormat = new AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            Protocol.DEFAULT_SAMPLE_RATE,
            Protocol.DEFAULT_SAMPLE_BITS,
            Protocol.DEFAULT_CHANNELS,
            Protocol.DEFAULT_CHANNELS * (Protocol.DEFAULT_SAMPLE_BITS / 8),
            Protocol.DEFAULT_SAMPLE_RATE,
            false // Little-Endian
    );

    public RadioSender(Consumer<String> logger) {
        this.logger = logger;
    }

    public synchronized void initSocket(NetworkInterface nif, int port, int ttl) throws IOException {
        closeSocketsOnly();
        this.nif = nif;
        this.multicastPort = port;
        this.ttl = ttl;

        multicastSocket = new MulticastSocket();
        if (nif != null) {
            multicastSocket.setNetworkInterface(nif);
        }
        multicastSocket.setTimeToLive(ttl);

        startStatListener();
        startMetaScheduler();
    }

    public void setTtl(int newTtl) {
        this.ttl = newTtl;
        if (multicastSocket != null && !multicastSocket.isClosed()) {
            try {
                multicastSocket.setTimeToLive(newTtl);
                log("[SENDER] Đã cập nhật TTL = " + newTtl);
            } catch (IOException e) {
                log("[LỖI] Không thể đổi TTL: " + e.getMessage());
            }
        }
    }

    public void setSpeedFactor(double factor) {
        this.speedFactor = Math.max(0.25, Math.min(4.0, factor));
        log(String.format("[SENDER] Đã đổi tốc độ phát WAV sang %.2fx (%.1f gói/giây)",
                this.speedFactor, 50.0 * this.speedFactor));
    }

    public boolean isSocketReady() {
        return multicastSocket != null && !multicastSocket.isClosed();
    }

    public int getWavSeq() {
        return wavSeq;
    }

    public int getMicSeq() {
        return micSeq;
    }

    public long getTotalBytesSent() {
        return totalBytesSent;
    }

    private void startMetaScheduler() {
        if (metaScheduler != null) {
            metaScheduler.shutdownNow();
        }
        metaScheduler = Executors.newSingleThreadScheduledExecutor();
        metaScheduler.scheduleAtFixedRate(() -> {
            try {
                if (wavRunning && ch1Group != null) {
                    byte[] meta1 = Protocol.encodeMeta((byte) 1,
                            Protocol.DEFAULT_SAMPLE_RATE, Protocol.DEFAULT_SAMPLE_BITS,
                            Protocol.DEFAULT_CHANNELS, Protocol.DEFAULT_FRAME_MS,
                            "Kenh 1 - Radio WAV");
                    sendRaw(meta1, ch1Group);
                }
                if (micRunning && ch2Group != null) {
                    byte[] meta2 = Protocol.encodeMeta((byte) 2,
                            Protocol.DEFAULT_SAMPLE_RATE, Protocol.DEFAULT_SAMPLE_BITS,
                            Protocol.DEFAULT_CHANNELS, Protocol.DEFAULT_FRAME_MS,
                            "Kenh 2 - Micro Live");
                    sendRaw(meta2, ch2Group);
                }
            } catch (Exception ignored) {
            }
        }, 0, 1, TimeUnit.SECONDS);
    }

    private void startStatListener() {
        statRunning = true;
        statThread = new Thread(() -> {
            try {
                statSocket = new DatagramSocket(Protocol.DEFAULT_UNICAST_PORT);
                byte[] buf = new byte[512];
                log("[UNICAST] Đang lắng nghe báo cáo STAT_REPORT tại cổng " + Protocol.DEFAULT_UNICAST_PORT);
                while (statRunning && !statSocket.isClosed()) {
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    statSocket.receive(dp);
                    if (Protocol.isValidMagic(dp.getData(), dp.getLength())
                            && Protocol.getPacketType(dp.getData(), dp.getLength()) == Protocol.TYPE_STAT_REPORT) {
                        Protocol.StatReportPacket st = Protocol.decodeStat(dp.getData(), dp.getLength());
                        if (st != null) {
                            log(String.format("[STAT từ %s] Kênh %d | Nhận: %d | Mất: %d | Đệm: %dms",
                                    dp.getAddress().getHostAddress(), st.channelId,
                                    st.recvCount, st.lostCount, st.bufferMs));
                        }
                    }
                }
            } catch (IOException e) {
                if (statRunning) {
                    log("[UNICAST] Dừng lắng nghe cổng " + Protocol.DEFAULT_UNICAST_PORT + ": " + e.getMessage());
                }
            }
        }, "Stat-Listener");
        statThread.setDaemon(true);
        statThread.start();
    }

    public void startWavChannel(String groupIp, File wavFile) throws IOException {
        stopWavChannel();
        if (!wavFile.exists()) {
            throw new IOException("Không tìm thấy tệp WAV: " + wavFile.getAbsolutePath());
        }
        ch1Group = InetAddress.getByName(groupIp);
        wavRunning = true;
        wavSeq = 0;

        wavThread = new Thread(() -> streamWavLoop(wavFile), "Sender-WAV-Ch1");
        wavThread.setDaemon(true);
        wavThread.start();
        log("[KÊNH 1 - WAV] Bắt đầu phát " + wavFile.getName() + " -> " + groupIp + ":" + multicastPort + " (TTL=" + ttl + ")");
    }

    private void streamWavLoop(File wavFile) {
        int frameBytes = Protocol.calcFrameSizeBytes(
                Protocol.DEFAULT_SAMPLE_RATE, Protocol.DEFAULT_SAMPLE_BITS,
                Protocol.DEFAULT_CHANNELS, Protocol.DEFAULT_FRAME_MS);
        byte[] frameBuf = new byte[frameBytes];
        long baseFrameNs = Protocol.DEFAULT_FRAME_MS * 1_000_000L;

        while (wavRunning) {
            try (AudioInputStream raw = AudioSystem.getAudioInputStream(wavFile);
                 AudioInputStream pcm = AudioSystem.getAudioInputStream(pcmFormat, raw)) {

                long nextSendNs = System.nanoTime();
                while (wavRunning) {
                    int bytesRead = readFully(pcm, frameBuf, frameBytes);
                    if (bytesRead <= 0) {
                        log("[KÊNH 1 - WAV] Hết tệp, tự động phát lặp lại từ đầu...");
                        break;
                    }
                    if (bytesRead < frameBytes) {
                        for (int i = bytesRead; i < frameBytes; i++) {
                            frameBuf[i] = 0;
                        }
                    }
                    byte[] pkt = Protocol.encodeAudioData((byte) 1, wavSeq++, System.currentTimeMillis(), frameBuf, frameBytes);
                    sendRaw(pkt, ch1Group);

                    long intervalNs = (long) (baseFrameNs / speedFactor);
                    nextSendNs += intervalNs;
                    long sleepNs = nextSendNs - System.nanoTime();
                    if (sleepNs > 1_000_000L) {
                        Thread.sleep(sleepNs / 1_000_000L, (int) (sleepNs % 1_000_000L));
                    } else if (sleepNs < -200_000_000L) {
                        nextSendNs = System.nanoTime();
                    }
                }
            } catch (Exception e) {
                if (wavRunning) {
                    log("[LỖI WAV] " + e.getMessage());
                }
                break;
            }
        }
    }

    public void startMicChannel(String groupIp) throws IOException {
        stopMicChannel();
        ch2Group = InetAddress.getByName(groupIp);
        micRunning = true;
        micSeq = 0;

        micThread = new Thread(this::streamMicLoop, "Sender-Mic-Ch2");
        micThread.setDaemon(true);
        micThread.start();
        log("[KÊNH 2 - MICRO] Bắt đầu thu âm trực tiếp -> " + groupIp + ":" + multicastPort + " (TTL=" + ttl + ")");
    }

    private void streamMicLoop() {
        int frameBytes = Protocol.calcFrameSizeBytes(
                Protocol.DEFAULT_SAMPLE_RATE, Protocol.DEFAULT_SAMPLE_BITS,
                Protocol.DEFAULT_CHANNELS, Protocol.DEFAULT_FRAME_MS);
        byte[] frameBuf = new byte[frameBytes];

        DataLine.Info info = new DataLine.Info(TargetDataLine.class, pcmFormat);
        if (!AudioSystem.isLineSupported(info)) {
            log("[LỖI MICRO] Máy không hỗ trợ thu âm PCM 16kHz 16-bit Mono.");
            micRunning = false;
            return;
        }

        try (TargetDataLine mic = (TargetDataLine) AudioSystem.getLine(info)) {
            mic.open(pcmFormat, frameBytes * 4);
            mic.start();
            while (micRunning) {
                int read = mic.read(frameBuf, 0, frameBytes);
                if (read > 0) {
                    byte[] pkt = Protocol.encodeAudioData((byte) 2, micSeq++, System.currentTimeMillis(), frameBuf, read);
                    sendRaw(pkt, ch2Group);
                }
            }
            mic.stop();
        } catch (Exception e) {
            if (micRunning) {
                log("[LỖI MICRO] " + e.getMessage());
            }
        }
    }

    private synchronized void sendRaw(byte[] data, InetAddress group) throws IOException {
        if (multicastSocket != null && !multicastSocket.isClosed()) {
            DatagramPacket dp = new DatagramPacket(data, data.length, group, multicastPort);
            multicastSocket.send(dp);
            totalBytesSent += data.length;
        }
    }

    private int readFully(AudioInputStream in, byte[] buf, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int r = in.read(buf, total, len - total);
            if (r == -1) {
                return total == 0 ? -1 : total;
            }
            total += r;
        }
        return total;
    }

    public void stopWavChannel() {
        wavRunning = false;
        if (wavThread != null) {
            wavThread.interrupt();
        }
    }

    public void stopMicChannel() {
        micRunning = false;
        if (micThread != null) {
            micThread.interrupt();
        }
    }

    private void closeSocketsOnly() {
        statRunning = false;
        if (metaScheduler != null) {
            metaScheduler.shutdownNow();
        }
        if (statSocket != null && !statSocket.isClosed()) {
            statSocket.close();
        }
        if (multicastSocket != null && !multicastSocket.isClosed()) {
            multicastSocket.close();
        }
    }

    public void stopAll() {
        stopWavChannel();
        stopMicChannel();
        closeSocketsOnly();
        log("[SENDER] Đã dừng toàn bộ luồng phát.");
    }

    private void log(String msg) {
        if (logger != null) {
            logger.accept(msg);
        }
    }
}
/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package nhom08;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Scanner;
/**
 *
 * @author ADMIN
 */
public class RadioApp extends JFrame {
    private final List<NetUtils.NetItem> netItems = NetUtils.listMulticastInterfaces();
    private final RadioSender sender;
    private final RadioReceiver receiver;

    // Sender UI
    private JComboBox<NetUtils.NetItem> cbSenderNif;
    private JTextField txtCh1Group, txtCh2Group, txtSenderPort, txtWavPath;
    private JSpinner spTtl;
    private JComboBox<String> cbSpeed;
    private JLabel lblSenderStats;
    private JTextArea txtSenderLog;

    // Receiver UI
    private JComboBox<NetUtils.NetItem> cbRecvNif;
    private JTextField txtRecvPort;
    private JComboBox<String> cbChannel;
    private JSlider slJitter;
    private JLabel lblJitterVal, lblRecvStats, lblChannelInfo;
    private JProgressBar pbBuffer;
    private JCheckBox chkPlcRepeat, chkCsv;
    private JTextArea txtRecvLog;

    private Timer uiTimer;

    public RadioApp() {
        super("BAI08 - Nhóm 08 - BT04 Radio Nội Bộ UDP Multicast (M081)");
        this.sender = new RadioSender(this::appendSenderLog);
        this.receiver = new RadioReceiver(this::appendRecvLog);

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(860, 620);
        setLocationRelativeTo(null);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("1. SENDER (Phát Radio 2 Kênh)", buildSenderPanel());
        tabs.addTab("2. RECEIVER (Nghe Radio & Jitter Buffer)", buildReceiverPanel());
        add(tabs);

        uiTimer = new Timer(500, e -> refreshStats());
        uiTimer.start();

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                sender.stopAll();
                receiver.stop();
            }
        });
    }

    private JPanel buildSenderPanel() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel cfg = new JPanel(new GridLayout(5, 2, 8, 6));
        cbSenderNif = new JComboBox<>(netItems.toArray(new NetUtils.NetItem[0]));
        txtCh1Group = new JTextField(Protocol.DEFAULT_GROUP_CH1);
        txtCh2Group = new JTextField(Protocol.DEFAULT_GROUP_CH2);
        txtSenderPort = new JTextField(String.valueOf(Protocol.DEFAULT_MULTICAST_PORT));
        spTtl = new JSpinner(new SpinnerNumberModel(Protocol.DEFAULT_TTL, 0, 16, 1));
        cbSpeed = new JComboBox<>(new String[]{"1.0x (Chuẩn 50 gói/s)", "2.0x (Nhanh gấp đôi - TC05)", "0.5x (Chậm một nửa - TC05)"});

        JPanel wavPick = new JPanel(new BorderLayout(4, 0));
        txtWavPath = new JTextField("audio/test.wav");
        JButton btnBrowse = new JButton("Chọn WAV...");
        btnBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(".");
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                txtWavPath.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        wavPick.add(txtWavPath, BorderLayout.CENTER);
        wavPick.add(btnBrowse, BorderLayout.EAST);

        cfg.add(new JLabel("Card mạng gửi (chọn Wi-Fi thật):"));
        cfg.add(cbSenderNif);

        JPanel pGroups = new JPanel(new GridLayout(1, 4, 4, 0));
        pGroups.add(new JLabel("K1:"));
        pGroups.add(txtCh1Group);
        pGroups.add(new JLabel("K2:"));
        pGroups.add(txtCh2Group);
        cfg.add(new JLabel("Địa chỉ nhóm Kênh 1 (WAV) & Kênh 2 (Mic):"));
        cfg.add(pGroups);

        JPanel pPortTtl = new JPanel(new GridLayout(1, 4, 4, 0));
        pPortTtl.add(new JLabel("Port:"));
        pPortTtl.add(txtSenderPort);
        pPortTtl.add(new JLabel("TTL:"));
        pPortTtl.add(spTtl);
        cfg.add(new JLabel("Cổng Multicast & TTL (đổi trực tiếp):"));
        cfg.add(pPortTtl);

        cfg.add(new JLabel("Tệp âm thanh WAV (Kênh 1):"));
        cfg.add(wavPick);

        cfg.add(new JLabel("Tốc độ phát WAV (Kiểm thử TC05):"));
        cfg.add(cbSpeed);

        spTtl.addChangeListener(e -> sender.setTtl((Integer) spTtl.getValue()));
        cbSpeed.addActionListener(e -> {
            int idx = cbSpeed.getSelectedIndex();
            sender.setSpeedFactor(idx == 1 ? 2.0 : (idx == 2 ? 0.5 : 1.0));
        });

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        JButton btnStartWav = new JButton("Phát Kênh 1 (WAV)");
        JButton btnStartMic = new JButton("Phát Kênh 2 (Micro)");
        JButton btnStopAll = new JButton("Dừng tất cả");
        JButton btnBadMagic = new JButton("Bắn 50 gói rác M991 (TC06)");

        btnStartWav.addActionListener(e -> {
            try {
                NetUtils.NetItem item = (NetUtils.NetItem) cbSenderNif.getSelectedItem();
                if (item == null) return;
                if (!sender.isSocketReady()) {
                    sender.initSocket(item.nif, Integer.parseInt(txtSenderPort.getText().trim()), (Integer) spTtl.getValue());
                }
                sender.startWavChannel(txtCh1Group.getText().trim(), new File(txtWavPath.getText().trim()));
            } catch (Exception ex) {
                appendSenderLog("[LỖI] " + ex.getMessage());
            }
        });

        btnStartMic.addActionListener(e -> {
            try {
                NetUtils.NetItem item = (NetUtils.NetItem) cbSenderNif.getSelectedItem();
                if (item == null) return;
                if (!sender.isSocketReady()) {
                    sender.initSocket(item.nif, Integer.parseInt(txtSenderPort.getText().trim()), (Integer) spTtl.getValue());
                }
                sender.startMicChannel(txtCh2Group.getText().trim());
            } catch (Exception ex) {
                appendSenderLog("[LỖI] " + ex.getMessage());
            }
        });

        btnStopAll.addActionListener(e -> sender.stopAll());
        btnBadMagic.addActionListener(e -> {
            NetUtils.NetItem item = (NetUtils.NetItem) cbSenderNif.getSelectedItem();
            if (item != null) {
                BadMagicTester.sendBadPackets(item.nif, txtCh1Group.getText().trim(),
                        Integer.parseInt(txtSenderPort.getText().trim()), 50, this::appendSenderLog);
            }
        });

        btns.add(btnStartWav);
        btns.add(btnStartMic);
        btns.add(btnStopAll);
        btns.add(btnBadMagic);

        lblSenderStats = new JLabel("Trạng thái: Chưa phát | WAV seq: 0 | Mic seq: 0 | Tổng gửi: 0 KB");
        lblSenderStats.setFont(new Font("SansSerif", Font.BOLD, 12));

        JPanel top = new JPanel(new BorderLayout(4, 6));
        top.add(cfg, BorderLayout.NORTH);
        top.add(btns, BorderLayout.CENTER);
        top.add(lblSenderStats, BorderLayout.SOUTH);

        txtSenderLog = new JTextArea();
        txtSenderLog.setEditable(false);
        txtSenderLog.setFont(new Font("Monospaced", Font.PLAIN, 12));

        root.add(top, BorderLayout.NORTH);
        root.add(new JScrollPane(txtSenderLog), BorderLayout.CENTER);
        return root;
    }

    private JPanel buildReceiverPanel() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel cfg = new JPanel(new GridLayout(5, 2, 8, 6));
        cbRecvNif = new JComboBox<>(netItems.toArray(new NetUtils.NetItem[0]));
        txtRecvPort = new JTextField(String.valueOf(Protocol.DEFAULT_MULTICAST_PORT));
        cbChannel = new JComboBox<>(new String[]{
                "Kênh 1 - WAV (" + Protocol.DEFAULT_GROUP_CH1 + ")",
                "Kênh 2 - Micro (" + Protocol.DEFAULT_GROUP_CH2 + ")"
        });

        JPanel pJitter = new JPanel(new BorderLayout(6, 0));
        slJitter = new JSlider(100, 500, 250);
        slJitter.setMajorTickSpacing(100);
        slJitter.setPaintTicks(true);
        lblJitterVal = new JLabel("250 ms");
        slJitter.addChangeListener(e -> {
            int val = slJitter.getValue();
            lblJitterVal.setText(val + " ms");
            receiver.getJitterBuffer().setTargetDelayMs(val);
        });
        pJitter.add(slJitter, BorderLayout.CENTER);
        pJitter.add(lblJitterVal, BorderLayout.EAST);

        JPanel pOpts = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        chkPlcRepeat = new JCheckBox("Bật PLC lặp khung trước (bỏ tick = chèn im lặng)", true);
        chkCsv = new JCheckBox("Ghi log CSV (logs/)", true);
        chkPlcRepeat.addActionListener(e -> receiver.getJitterBuffer().setPlcRepeat(chkPlcRepeat.isSelected()));
        pOpts.add(chkPlcRepeat);
        pOpts.add(chkCsv);

        cfg.add(new JLabel("Card mạng nhận (chọn Wi-Fi thật):"));
        cfg.add(cbRecvNif);
        cfg.add(new JLabel("Cổng Multicast:"));
        cfg.add(txtRecvPort);
        cfg.add(new JLabel("Chọn kênh nghe (chuyển tức thì):"));
        cfg.add(cbChannel);
        cfg.add(new JLabel("Kích thước bộ đệm Jitter (100 - 500 ms):"));
        cfg.add(pJitter);
        cfg.add(new JLabel("Tùy chọn che lỗi (PLC) & Log:"));
        cfg.add(pOpts);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        JButton btnStart = new JButton("Bắt đầu nghe");
        JButton btnSwitch = new JButton("Chuyển kênh ngay");
        JButton btnStop = new JButton("Dừng nghe");

        btnStart.addActionListener(e -> {
            try {
                NetUtils.NetItem item = (NetUtils.NetItem) cbRecvNif.getSelectedItem();
                if (item == null) return;
                boolean isCh1 = cbChannel.getSelectedIndex() == 0;
                String group = isCh1 ? Protocol.DEFAULT_GROUP_CH1 : Protocol.DEFAULT_GROUP_CH2;
                byte chId = (byte) (isCh1 ? 1 : 2);
                receiver.start(item.nif, group, Integer.parseInt(txtRecvPort.getText().trim()),
                        chId, slJitter.getValue(), chkPlcRepeat.isSelected(), chkCsv.isSelected());
            } catch (Exception ex) {
                appendRecvLog("[LỖI] " + ex.getMessage());
            }
        });

        btnSwitch.addActionListener(e -> {
            try {
                boolean isCh1 = cbChannel.getSelectedIndex() == 0;
                String group = isCh1 ? Protocol.DEFAULT_GROUP_CH1 : Protocol.DEFAULT_GROUP_CH2;
                receiver.switchChannel(group, (byte) (isCh1 ? 1 : 2));
            } catch (Exception ex) {
                appendRecvLog("[LỖI CHUYỂN KÊNH] " + ex.getMessage());
            }
        });

        btnStop.addActionListener(e -> {
            receiver.stop();
            appendRecvLog("[RECEIVER] Đã dừng nghe và đóng file CSV.");
        });

        btns.add(btnStart);
        btns.add(btnSwitch);
        btns.add(btnStop);

        lblChannelInfo = new JLabel("Kênh hiện tại: Chưa kết nối");
        lblRecvStats = new JLabel("Nhận: 0 | Mất: 0 (0.00%) | Sai thứ tự: 0 | Trễ: 0 | Sai Magic: 0 | Jitter: 0.0ms");
        lblRecvStats.setFont(new Font("SansSerif", Font.BOLD, 12));

        pbBuffer = new JProgressBar(0, 600);
        pbBuffer.setStringPainted(true);
        pbBuffer.setString("Mức Jitter Buffer: 0 ms");

        JPanel statsPanel = new JPanel(new GridLayout(3, 1, 2, 2));
        statsPanel.add(lblChannelInfo);
        statsPanel.add(lblRecvStats);
        statsPanel.add(pbBuffer);

        JPanel top = new JPanel(new BorderLayout(4, 6));
        top.add(cfg, BorderLayout.NORTH);
        top.add(btns, BorderLayout.CENTER);
        top.add(statsPanel, BorderLayout.SOUTH);

        txtRecvLog = new JTextArea();
        txtRecvLog.setEditable(false);
        txtRecvLog.setFont(new Font("Monospaced", Font.PLAIN, 12));

        root.add(top, BorderLayout.NORTH);
        root.add(new JScrollPane(txtRecvLog), BorderLayout.CENTER);
        return root;
    }

    private void refreshStats() {
        lblSenderStats.setText(String.format("WAV seq: %d | Mic seq: %d | Tổng gửi: %.1f KB",
                sender.getWavSeq(), sender.getMicSeq(), sender.getTotalBytesSent() / 1024.0));

        JitterBuffer.Stats st = receiver.getJitterBuffer().getStats();
        lblChannelInfo.setText("Kênh hiện tại: " + receiver.getCurrentChannelName());
        lblRecvStats.setText(String.format(
                "Nhận: %d | Mất: %d (%.2f%%) | Sai TT: %d | Trễ: %d | Cạn/Tràn: %d/%d | Sai M081: %d | Jitter: %.1fms",
                st.received, st.lost, st.getActualLossPercent(), st.outOfOrder, st.late,
                st.underrun, st.overflow, receiver.getBadMagicCount(), st.jitterMs));
        pbBuffer.setValue(Math.min(600, st.bufferedMs));
        pbBuffer.setString("Mức Jitter Buffer: " + st.bufferedMs + " ms (Mục tiêu: " + slJitter.getValue() + " ms)");
    }

    private void appendSenderLog(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss").format(new Date());
        SwingUtilities.invokeLater(() -> {
            txtSenderLog.append("[" + ts + "] " + msg + "\n");
            txtSenderLog.setCaretPosition(txtSenderLog.getDocument().getLength());
        });
    }

    private void appendRecvLog(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss").format(new Date());
        SwingUtilities.invokeLater(() -> {
            txtRecvLog.append("[" + ts + "] " + msg + "\n");
            txtRecvLog.setCaretPosition(txtRecvLog.getDocument().getLength());
        });
    }

    // ==================== CHẾ ĐỘ CONSOLE (CHO ANDROID TERMUX / --console) ====================
    private static void runConsoleMode() throws Exception {
        Scanner sc = new Scanner(System.in);
        List<NetUtils.NetItem> items = NetUtils.listMulticastInterfaces();
        System.out.println("=== BAI08 - NHÓM 08 - BT04 RADIO MULTICAST (CONSOLE MODE) ===");
        if (items.isEmpty()) {
            System.out.println("Không tìm thấy card mạng hỗ trợ Multicast!");
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            System.out.println(i + ". " + items.get(i));
        }
        System.out.print("Chọn số thứ tự card mạng (VD: 0): ");
        int idx = Integer.parseInt(sc.nextLine().trim());
        NetUtils.NetItem chosen = items.get(idx);

        System.out.print("Chọn kênh nghe (1 = 239.255.8.1, 2 = 239.255.8.2): ");
        int ch = Integer.parseInt(sc.nextLine().trim());
        String group = (ch == 2) ? Protocol.DEFAULT_GROUP_CH2 : Protocol.DEFAULT_GROUP_CH1;

        System.out.print("Nhập kích thước Jitter Buffer ms (100-500, VD 250): ");
        int jb = Integer.parseInt(sc.nextLine().trim());

        RadioReceiver rx = new RadioReceiver(System.out::println);
        rx.start(chosen.nif, group, Protocol.DEFAULT_MULTICAST_PORT, (byte) ch, jb, true, true);

        System.out.println("Lệnh: '1' (Kênh 1), '2' (Kênh 2), 's' (Xem thống kê), 'b' (Bắn 50 gói rác M991), 'q' (Thoát)");
        while (true) {
            String cmd = sc.nextLine().trim();
            if (cmd.equalsIgnoreCase("q")) {
                rx.stop();
                break;
            } else if (cmd.equals("1")) {
                rx.switchChannel(Protocol.DEFAULT_GROUP_CH1, (byte) 1);
            } else if (cmd.equals("2")) {
                rx.switchChannel(Protocol.DEFAULT_GROUP_CH2, (byte) 2);
            } else if (cmd.equalsIgnoreCase("b")) {
                BadMagicTester.sendBadPackets(chosen.nif, Protocol.DEFAULT_GROUP_CH1,
                        Protocol.DEFAULT_MULTICAST_PORT, 50, System.out::println);
            } else if (cmd.equalsIgnoreCase("s")) {
                JitterBuffer.Stats st = rx.getJitterBuffer().getStats();
                System.out.printf("Nhận: %d | Mất: %d (%.2f%%) | Sai TT: %d | Trễ: %d | Đệm: %dms | Sai M081: %d%n",
                        st.received, st.lost, st.getActualLossPercent(), st.outOfOrder, st.late,
                        st.bufferedMs, rx.getBadMagicCount());
            }
        }
    }

    public static void main(String[] args) throws Exception {
        // Ép dùng IPv4 để tránh lỗi MulticastSocket trên macOS và Windows
        System.setProperty("java.net.preferIPv4Stack", "true");

        boolean console = GraphicsEnvironment.isHeadless();
        for (String a : args) {
            if ("--console".equalsIgnoreCase(a)) {
                console = true;
            }
        }
        if (console) {
            runConsoleMode();
        } else {
            SwingUtilities.invokeLater(() -> new RadioApp().setVisible(true));
        }
    }
}

/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package nhom08;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
/**
 *
 * @author ADMIN
 */
public class BadMagicTester {
    public static void sendBadPackets(NetworkInterface nif, String groupIp, int port, int count, Consumer<String> logger) {
        new Thread(() -> {
            try (MulticastSocket ms = new MulticastSocket()) {
                if (nif != null) {
                    ms.setNetworkInterface(nif);
                }
                ms.setTimeToLive(1);
                InetAddress group = InetAddress.getByName(groupIp);
                for (int i = 1; i <= count; i++) {
                    String msg = "M991_FAKE_PACKET_" + i;
                    byte[] data = msg.getBytes(StandardCharsets.US_ASCII);
                    ms.send(new DatagramPacket(data, data.length, group, port));
                    Thread.sleep(20);
                }
                if (logger != null) {
                    logger.accept("[TC06] Đã gửi xong " + count + " gói sai định danh ('M991') tới " + groupIp + ":" + port);
                }
            } catch (Exception e) {
                if (logger != null) {
                    logger.accept("[LỖI TC06] " + e.getMessage());
                }
            }
        }, "BadMagic-Tester").start();
    }

    public static void main(String[] args) {
        System.setProperty("java.net.preferIPv4Stack", "true");
        List<NetUtils.NetItem> list = NetUtils.listMulticastInterfaces();
        if (list.isEmpty()) {
            System.out.println("Không tìm thấy card mạng hỗ trợ Multicast.");
            return;
        }
        NetworkInterface nif = list.get(0).nif;
        System.out.println("Dùng card: " + list.get(0));
        sendBadPackets(nif, Protocol.DEFAULT_GROUP_CH1, Protocol.DEFAULT_MULTICAST_PORT, 50, System.out::println);
    }
}

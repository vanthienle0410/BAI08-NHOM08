package nhom08;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Tiện ích liệt kê và chọn NetworkInterface hỗ trợ Multicast (ưu tiên card có IPv4)
 * Thành viên phụ trách: Lê Văn Thiên (2380602096)
 */
public class NetUtils {

    public static class NetItem {
        public final NetworkInterface nif;
        public final String ipv4;

        public NetItem(NetworkInterface nif, String ipv4) {
            this.nif = nif;
            this.ipv4 = ipv4;
        }

        @Override
        public String toString() {
            return nif.getName() + " | " + nif.getDisplayName() + " (" + ipv4 + ")";
        }
    }

    public static List<NetItem> listMulticastInterfaces() {
        List<NetItem> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (ni.isUp() && ni.supportsMulticast() && !ni.isLoopback()) {
                    String ipv4 = getIpv4Address(ni);
                    if (ipv4 != null) {
                        result.add(new NetItem(ni, ipv4));
                    }
                }
            }
        } catch (SocketException e) {
            System.err.println("Lỗi liệt kê card mạng: " + e.getMessage());
        }
        return result;
    }

    public static String getIpv4Address(NetworkInterface ni) {
        for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
            if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                return addr.getHostAddress();
            }
        }
        return null;
    }

    public static NetworkInterface findInterfaceByName(String name) {
        for (NetItem item : listMulticastInterfaces()) {
            if (item.nif.getName().equalsIgnoreCase(name)) {
                return item.nif;
            }
        }
        return null;
    }
}
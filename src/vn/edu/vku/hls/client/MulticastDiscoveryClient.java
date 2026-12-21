package vn.edu.vku.hls.client;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * Client tự động dò tìm HLS Server và lắng nghe sự kiện trong LAN bằng MulticastSocket (Bài 6).
 * Sử dụng joinGroup(SocketAddress, NetworkInterface) tương thích JDK 14+ (không dùng hàm deprecated).
 */
public class MulticastDiscoveryClient {
    public static class DiscoveredServer {
        public final String host;
        public final int httpPort;
        public final int rmiPort;
        public final int readyVideos;
        public final String status;

        public DiscoveredServer(String host, int httpPort, int rmiPort, int readyVideos, String status) {
            this.host = host;
            this.httpPort = httpPort;
            this.rmiPort = rmiPort;
            this.readyVideos = readyVideos;
            this.status = status;
        }

        @Override
        public String toString() {
            return String.format("%s | HTTP:%d | RMI:%d | Videos:%d | %s",
                    host, httpPort, rmiPort, readyVideos, status);
        }
    }

    public static DiscoveredServer discoverOnce(String groupIp, int port, int timeoutMs) throws IOException {
        InetAddress group = InetAddress.getByName(groupIp);
        InetSocketAddress groupAddr = new InetSocketAddress(group, port);
        List<NetworkInterface> joined = new ArrayList<>();

        try (MulticastSocket socket = new MulticastSocket(port)) {
            socket.setReuseAddress(true);
            socket.setSoTimeout(timeoutMs);
            joinAllActiveInterfaces(socket, groupAddr, joined);

            byte[] buf = new byte[1024];
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException ste) {
                    break;
                }
                String msg = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                DiscoveredServer parsed = parseBeacon(msg);
                if (parsed != null) {
                    leaveAll(socket, groupAddr, joined);
                    return parsed;
                }
            }
            leaveAll(socket, groupAddr, joined);
        }
        return null;
    }

    public static DiscoveredServer parseBeacon(String msg) {
        if (msg == null || !msg.startsWith("HLS_SERVER|")) return null;
        String[] parts = msg.split("\\|");
        if (parts.length < 6) return null;
        try {
            return new DiscoveredServer(
                    parts[1],
                    Integer.parseInt(parts[2]),
                    Integer.parseInt(parts[3]),
                    Integer.parseInt(parts[4]),
                    parts[5]
            );
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void joinAllActiveInterfaces(MulticastSocket socket, InetSocketAddress groupAddr,
                                                List<NetworkInterface> joined) {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                try {
                    if (nif.isUp() && nif.supportsMulticast()) {
                        socket.joinGroup(groupAddr, nif);
                        joined.add(nif);
                    }
                } catch (IOException ignored) {
                }
            }
        } catch (IOException ignored) {}
    }

    private static void leaveAll(MulticastSocket socket, InetSocketAddress groupAddr,
                                 List<NetworkInterface> joined) {
        for (NetworkInterface nif : joined) {
            try { socket.leaveGroup(groupAddr, nif); } catch (IOException ignored) {}
        }
    }

    public static void main(String[] args) throws IOException {
        String groupIp = args.length > 0 ? args[0] : "239.1.1.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 4446;

        InetAddress group = InetAddress.getByName(groupIp);
        InetSocketAddress groupAddr = new InetSocketAddress(group, port);
        List<NetworkInterface> joined = new ArrayList<>();

        System.out.println("Đang lắng nghe UDP Multicast " + groupIp + ":" + port + " (Ctrl+C để thoát)...");
        try (MulticastSocket socket = new MulticastSocket(port)) {
            socket.setReuseAddress(true);
            joinAllActiveInterfaces(socket, groupAddr, joined);
            byte[] buf = new byte[1024];
            while (true) {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                socket.receive(packet);
                String msg = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                System.out.println("[Từ " + packet.getAddress().getHostAddress() + "] " + msg);
            }
        }
    }
}

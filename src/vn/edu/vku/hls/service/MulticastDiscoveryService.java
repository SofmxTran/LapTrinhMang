package vn.edu.vku.hls.service;

import vn.edu.vku.hls.data.VideoRepository;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Dịch vụ quảng bá Server và phát thông báo thời gian thực bằng UDP Multicast (Bài 5 & Bài 6).
 * Sử dụng địa chỉ phạm vi quản trị cục bộ 239.1.1.1 (RFC 2365, nằm trong lớp D 224.0.0.0 - 239.255.255.255).
 */
public class MulticastDiscoveryService {
    private final String multicastGroup;
    private final int multicastPort;
    private final String advertiseHost;
    private final int httpPort;
    private final int rmiPort;
    private final VideoRepository repository;
    private final ServerMonitorService monitor;

    private ScheduledExecutorService scheduler;
    private MulticastSocket socket;
    private InetAddress groupAddress;

    public MulticastDiscoveryService(String multicastGroup,
                                     int multicastPort,
                                     String advertiseHost,
                                     int httpPort,
                                     int rmiPort,
                                     VideoRepository repository,
                                     ServerMonitorService monitor) {
        this.multicastGroup = multicastGroup;
        this.multicastPort = multicastPort;
        this.advertiseHost = advertiseHost;
        this.httpPort = httpPort;
        this.rmiPort = rmiPort;
        this.repository = repository;
        this.monitor = monitor;
    }

    public void start() {
        try {
            groupAddress = InetAddress.getByName(multicastGroup);
            socket = new MulticastSocket();
            socket.setTimeToLive(2); // Giới hạn trong mạng LAN cục bộ
            try {
                NetworkInterface nif = NetworkInterface.getByInetAddress(InetAddress.getByName(advertiseHost));
                if (nif != null && nif.isUp() && nif.supportsMulticast()) {
                    socket.setNetworkInterface(nif);
                }
            } catch (Exception ignored) {
            }

            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "multicast-beacon");
                t.setDaemon(true);
                return t;
            });
            scheduler.scheduleAtFixedRate(this::sendBeacon, 0, 3, TimeUnit.SECONDS);
            monitor.recordEvent("SYSTEM", "Multicast Discovery đang phát tới " + multicastGroup + ":" + multicastPort);
        } catch (IOException e) {
            monitor.recordEvent("SYSTEM", "Không thể khởi chạy Multicast Discovery: " + e.getMessage());
        }
    }

    private void sendBeacon() {
        String state = monitor.isStreamingEnabled() ? "ONLINE" : "PAUSED";
        String msg = String.format("HLS_SERVER|%s|%d|%d|%d|%s",
                advertiseHost, httpPort, rmiPort, repository.countReady(), state);
        sendPacket(msg);
    }

    public void broadcastEvent(String eventType, String payload) {
        String cleanPayload = payload == null ? "" : payload.replace("|", " ");
        String msg = "HLS_EVENT|" + eventType + "|" + cleanPayload;
        sendPacket(msg);
    }

    private synchronized void sendPacket(String message) {
        if (socket == null || socket.isClosed() || groupAddress == null) return;
        try {
            byte[] buf = message.getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(buf, buf.length, groupAddress, multicastPort);
            socket.send(packet);
        } catch (IOException ignored) {
            // Tránh làm ngập log nếu mạng Wi-Fi bị ngắt tạm thời
        }
    }

    public void stop() {
        if (scheduler != null) scheduler.shutdownNow();
        if (socket != null && !socket.isClosed()) socket.close();
    }
}

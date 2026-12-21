package vn.edu.vku.hls.server;

import vn.edu.vku.hls.data.VideoRepository;
import vn.edu.vku.hls.service.MulticastDiscoveryService;
import vn.edu.vku.hls.service.ServerMonitorService;
import vn.edu.vku.hls.service.StreamingControlImpl;
import vn.edu.vku.hls.service.TranscodingService;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Điểm khởi chạy hệ thống VKU HLS Video Streaming Server (Kiến trúc 3 lớp + SOA).
 * Tham số tùy chọn:
 *   --port 8000
 *   --rmi-port 1099
 *   --mcast-group 239.1.1.1
 *   --mcast-port 4446
 *   --host 192.168.1.x
 *   --input input.mp4
 */
public class ServerMain {
    public static void main(String[] args) throws Exception {
        int httpPort = 8000;
        int rmiPort = 1099;
        String multicastGroup = "239.1.1.1";
        int multicastPort = 4446;
        String hostOverride = null;
        String initialInput = "input.mp4";

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port" -> { if (i + 1 < args.length) httpPort = Integer.parseInt(args[++i]); }
                case "--rmi-port" -> { if (i + 1 < args.length) rmiPort = Integer.parseInt(args[++i]); }
                case "--mcast-group" -> { if (i + 1 < args.length) multicastGroup = args[++i]; }
                case "--mcast-port" -> { if (i + 1 < args.length) multicastPort = Integer.parseInt(args[++i]); }
                case "--host" -> { if (i + 1 < args.length) hostOverride = args[++i]; }
                case "--input" -> { if (i + 1 < args.length) initialInput = args[++i]; }
                default -> {}
            }
        }

        String advertiseHost = (hostOverride != null && !hostOverride.isBlank())
                ? hostOverride.trim()
                : detectLanIp();

        Path staticDir = Paths.get("static");
        Path videoDir = staticDir.resolve("videos");
        Path uploadDir = Paths.get("uploads");
        Path dbFile = Paths.get("data", "videos.json");

        Files.createDirectories(videoDir);
        Files.createDirectories(uploadDir);

        // 1. Tầng Dữ liệu (Data Tier)
        VideoRepository repository = new VideoRepository(dbFile, videoDir);

        // 2. Tầng Dịch vụ (Service Tier)
        // Kiểm tra nhanh FFmpeg trước khi tạo MonitorService
        ServerMonitorService monitor = new ServerMonitorService(
                repository, advertiseHost, httpPort, rmiPort, multicastGroup, multicastPort, isFfmpegOnPath()
        );
        MulticastDiscoveryService multicast = new MulticastDiscoveryService(
                multicastGroup, multicastPort, advertiseHost, httpPort, rmiPort, repository, monitor
        );
        TranscodingService transcoder = new TranscodingService(videoDir, repository, monitor, multicast);

        // 3. Tự động chuyển đổi input.mp4 nếu kho video trống
        if (repository.countAll() == 0 && Files.exists(Paths.get(initialInput))) {
            monitor.recordEvent("SYSTEM", "Phát hiện " + initialInput + ", tự động chuyển đổi sang HLS ABR...");
            transcoder.submitConversion(Paths.get(initialInput), "Video Demo (" + initialInput + ")", false);
        }

        // 4. Khởi chạy UDP Multicast Discovery
        multicast.start();

        // 5. Khởi chạy Java RMI Registry + Remote Service
        System.setProperty("java.rmi.server.hostname", advertiseHost);
        StreamingControlImpl rmiService = new StreamingControlImpl(monitor, repository, transcoder, multicast);
        Registry registry = LocateRegistry.createRegistry(rmiPort);
        registry.rebind("HlsStreamingControl", rmiService);
        monitor.recordEvent("SYSTEM", "Java RMI Registry sẵn sàng tại rmi://" + advertiseHost + ":" + rmiPort + "/HlsStreamingControl");

        // 6. Khởi chạy Raw TCP ServerSocket HTTP Streaming Server
        HttpStreamingServer httpServer = new HttpStreamingServer(
                httpPort, staticDir, uploadDir, repository, transcoder, monitor, multicast
        );
        httpServer.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nĐang tắt hệ thống HLS Server...");
            httpServer.stop();
            multicast.stop();
            transcoder.shutdown();
        }));

        System.out.println("============================================================");
        System.out.println("  VKU HLS VIDEO STREAMING SERVER (JAVA 3-TIER + SOA)       ");
        System.out.println("  Web Player (local) : http://localhost:" + httpPort);
        System.out.println("  Web Player (LAN)   : http://" + advertiseHost + ":" + httpPort);
        System.out.println("  Java RMI Endpoint  : rmi://" + advertiseHost + ":" + rmiPort + "/HlsStreamingControl");
        System.out.println("  UDP Multicast      : " + multicastGroup + ":" + multicastPort);
        System.out.println("  FFmpeg trên PATH   : " + (transcoder.isFfmpegAvailable() ? "CÓ" : "CHƯA CÓ"));
        System.out.println("============================================================");
    }

    private static boolean isFfmpegOnPath() {
        try {
            Process p = new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static String detectLanIp() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName("8.8.8.8"), 53);
            String ip = socket.getLocalAddress().getHostAddress();
            if (ip != null && !ip.equals("0.0.0.0")) {
                return ip;
            }
        } catch (Exception ignored) {}
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }
}

package vn.edu.vku.hls.server;

import vn.edu.vku.hls.data.VideoRepository;
import vn.edu.vku.hls.service.MulticastDiscoveryService;
import vn.edu.vku.hls.service.ServerMonitorService;
import vn.edu.vku.hls.service.TranscodingService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Parallel TCP Server theo mô hình Dispatcher Thread + Worker Thread Pool (Bài 4).
 * Tự quản lý ServerSocket, KHÔNG sử dụng framework HTTP bên ngoài.
 */
public class HttpStreamingServer {
    private final int port;
    private final Path staticDir;
    private final Path uploadDir;
    private final VideoRepository repository;
    private final TranscodingService transcoder;
    private final ServerMonitorService monitor;
    private final MulticastDiscoveryService multicast;

    private ServerSocket serverSocket;
    private ExecutorService workerPool;
    private volatile boolean running;

    public HttpStreamingServer(int port,
                               Path staticDir,
                               Path uploadDir,
                               VideoRepository repository,
                               TranscodingService transcoder,
                               ServerMonitorService monitor,
                               MulticastDiscoveryService multicast) {
        this.port = port;
        this.staticDir = staticDir;
        this.uploadDir = uploadDir;
        this.repository = repository;
        this.transcoder = transcoder;
        this.monitor = monitor;
        this.multicast = multicast;
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress("0.0.0.0", port), 64);
        workerPool = Executors.newFixedThreadPool(24);
        running = true;

        Thread dispatcher = new Thread(this::acceptLoop, "http-dispatcher");
        dispatcher.start();
        monitor.recordEvent("SYSTEM", "HTTP TCP ServerSocket đang lắng nghe tại cổng " + port);
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                workerPool.submit(new HttpConnectionHandler(
                        client, staticDir, uploadDir, repository, transcoder, monitor, multicast
                ));
            } catch (IOException e) {
                if (running) {
                    System.err.println("[HttpStreamingServer] Lỗi accept: " + e.getMessage());
                }
            }
        }
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null && !serverSocket.isClosed()) serverSocket.close();
        } catch (IOException ignored) {}
        if (workerPool != null) workerPool.shutdownNow();
    }
}

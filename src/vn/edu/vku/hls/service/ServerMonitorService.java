package vn.edu.vku.hls.service;

import vn.edu.vku.hls.data.VideoRepository;
import vn.edu.vku.hls.model.ClientSessionInfo;
import vn.edu.vku.hls.model.ServerEvent;
import vn.edu.vku.hls.model.ServerStatus;

import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Dịch vụ giám sát lưu lượng, danh sách client (IP/Port), trạng thái phát và đẩy sự kiện.
 */
public class ServerMonitorService {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final long ACTIVE_WINDOW_MS = 60_000L; // Client hoạt động trong 60 giây gần nhất
    private static final int MAX_EVENTS = 120;

    private final VideoRepository repository;
    private final String advertiseHost;
    private final int httpPort;
    private final int rmiPort;
    private final String multicastGroup;
    private final int multicastPort;
    private final boolean ffmpegAvailable;
    private final long startEpochMs = System.currentTimeMillis();

    private final AtomicBoolean streamingEnabled = new AtomicBoolean(true);
    private final AtomicLong totalRequests = new AtomicLong(0);
    private final AtomicLong totalBytesSent = new AtomicLong(0);
    private final AtomicLong totalNotModified = new AtomicLong(0);

    private final ConcurrentHashMap<String, ClientSessionInfo> clientsByIp = new ConcurrentHashMap<>();
    private final Deque<ServerEvent> recentEvents = new ArrayDeque<>();
    private final CopyOnWriteArrayList<Consumer<ServerEvent>> eventListeners = new CopyOnWriteArrayList<>();

    public ServerMonitorService(VideoRepository repository,
                                String advertiseHost,
                                int httpPort,
                                int rmiPort,
                                String multicastGroup,
                                int multicastPort,
                                boolean ffmpegAvailable) {
        this.repository = repository;
        this.advertiseHost = advertiseHost;
        this.httpPort = httpPort;
        this.rmiPort = rmiPort;
        this.multicastGroup = multicastGroup;
        this.multicastPort = multicastPort;
        this.ffmpegAvailable = ffmpegAvailable;
    }

    public boolean isStreamingEnabled() {
        return streamingEnabled.get();
    }

    public void setStreamingEnabled(boolean enabled) {
        boolean prev = streamingEnabled.getAndSet(enabled);
        if (prev != enabled) {
            recordEvent("CONTROL", enabled
                    ? "Đã KHÔI PHỤC (Resume) dịch vụ phát video HLS."
                    : "Đã TẠM DỪNG (Pause) dịch vụ phát các phân đoạn .ts.");
        }
    }

    public void addEventListener(Consumer<ServerEvent> listener) {
        eventListeners.add(listener);
    }

    public void removeEventListener(Consumer<ServerEvent> listener) {
        eventListeners.remove(listener);
    }

    public void recordRequest(String ip, int port, String method, String path,
                              int statusCode, long bytesSent, String userAgent, boolean isSegmentOrManifest) {
        totalRequests.incrementAndGet();
        if (bytesSent > 0) totalBytesSent.addAndGet(bytesSent);
        if (statusCode == 304) totalNotModified.incrementAndGet();

        long now = System.currentTimeMillis();
        String nowStr = LocalTime.now().format(TIME_FMT);

        clientsByIp.compute(ip, (k, existing) -> {
            ClientSessionInfo c = existing != null ? existing : new ClientSessionInfo(ip, port, userAgent);
            c.setLastPort(port);
            c.setLastMethod(method);
            c.setLastPath(path);
            c.setLastStatusCode(statusCode);
            c.setRequestCount(c.getRequestCount() + 1);
            c.setBytesSent(c.getBytesSent() + Math.max(0, bytesSent));
            c.setLastSeenEpochMs(now);
            c.setLastSeenFormatted(nowStr);
            if (userAgent != null && !userAgent.isBlank()) {
                c.setUserAgent(userAgent.length() > 80 ? userAgent.substring(0, 80) : userAgent);
            }
            return c;
        });

        if (isSegmentOrManifest || statusCode >= 400 || "POST".equals(method) || "HEAD".equals(method) || statusCode == 304) {
            String msg = String.format("%s:%d | %s %s -> %d (%.1f KB)",
                    ip, port, method, path, statusCode, bytesSent / 1024.0);
            recordEvent("HTTP", msg);
        }
    }

    public void recordEvent(String type, String message) {
        String nowStr = LocalTime.now().format(TIME_FMT);
        ServerEvent event = new ServerEvent(nowStr, type, message);
        synchronized (recentEvents) {
            recentEvents.addFirst(event);
            while (recentEvents.size() > MAX_EVENTS) {
                recentEvents.removeLast();
            }
        }
        System.out.println(event);
        for (Consumer<ServerEvent> listener : eventListeners) {
            try {
                listener.accept(event);
            } catch (Exception ignored) {
            }
        }
    }

    public ServerStatus getStatusSnapshot() {
        long now = System.currentTimeMillis();
        int active = 0;
        for (ClientSessionInfo c : clientsByIp.values()) {
            if (now - c.getLastSeenEpochMs() <= ACTIVE_WINDOW_MS) {
                active++;
            }
        }
        ServerStatus st = new ServerStatus();
        st.setStreamingEnabled(streamingEnabled.get());
        st.setAdvertiseHost(advertiseHost);
        st.setHttpPort(httpPort);
        st.setRmiPort(rmiPort);
        st.setMulticastGroup(multicastGroup);
        st.setMulticastPort(multicastPort);
        st.setActiveClientCount(active);
        st.setTotalClientCount(clientsByIp.size());
        st.setTotalRequests(totalRequests.get());
        st.setTotalBytesSent(totalBytesSent.get());
        st.setTotalNotModifiedCount(totalNotModified.get());
        st.setVideoCount(repository.countAll());
        st.setReadyVideoCount(repository.countReady());
        st.setUptimeSeconds((Instant.now().toEpochMilli() - startEpochMs) / 1000L);
        st.setFfmpegAvailable(ffmpegAvailable);
        return st;
    }

    public List<ClientSessionInfo> getClientsSnapshot() {
        List<ClientSessionInfo> out = new ArrayList<>(clientsByIp.values());
        out.sort(Comparator.comparingLong(ClientSessionInfo::getLastSeenEpochMs).reversed());
        return out;
    }

    public List<ServerEvent> getRecentEventsSnapshot() {
        synchronized (recentEvents) {
            return new ArrayList<>(recentEvents);
        }
    }
}

package vn.edu.vku.hls.service;

import vn.edu.vku.hls.data.VideoRepository;
import vn.edu.vku.hls.model.ClientSessionInfo;
import vn.edu.vku.hls.model.ServerEvent;
import vn.edu.vku.hls.model.ServerStatus;
import vn.edu.vku.hls.model.VideoInfo;
import vn.edu.vku.hls.rmi.AdminCallback;
import vn.edu.vku.hls.rmi.StreamingControlRemote;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hiện thực Remote Object cho Java RMI (Bài 8).
 * Từ JDK 15+, công cụ rmic đã bị gỡ bỏ; UnicastRemoteObject tự sinh dynamic proxy stub khi chạy.
 */
public class StreamingControlImpl extends UnicastRemoteObject implements StreamingControlRemote {
    private static final long serialVersionUID = 1L;

    private final transient ServerMonitorService monitor;
    private final transient VideoRepository repository;
    private final transient TranscodingService transcoder;
    private final transient MulticastDiscoveryService multicast;
    private final transient ConcurrentHashMap<String, AdminCallback> callbacks = new ConcurrentHashMap<>();

    public StreamingControlImpl(ServerMonitorService monitor,
                                VideoRepository repository,
                                TranscodingService transcoder,
                                MulticastDiscoveryService multicast) throws RemoteException {
        super();
        this.monitor = monitor;
        this.repository = repository;
        this.transcoder = transcoder;
        this.multicast = multicast;
        this.monitor.addEventListener(this::dispatchCallback);
    }

    private void dispatchCallback(ServerEvent event) {
        Iterator<Map.Entry<String, AdminCallback>> it = callbacks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, AdminCallback> entry = it.next();
            try {
                entry.getValue().onServerEvent(event);
            } catch (Exception e) {
                // Tự động hủy đăng ký nếu Admin Client đã ngắt kết nối đột ngột
                callbacks.remove(entry.getKey());
                System.err.println("[RMI] Đã ngắt callback lỗi của Admin: " + entry.getKey());
            }
        }
    }

    @Override
    public ServerStatus getServerStatus() throws RemoteException {
        return monitor.getStatusSnapshot();
    }

    @Override
    public List<VideoInfo> listVideos() throws RemoteException {
        return repository.findAll();
    }

    @Override
    public List<ClientSessionInfo> getClients() throws RemoteException {
        return monitor.getClientsSnapshot();
    }

    @Override
    public List<ServerEvent> getRecentEvents() throws RemoteException {
        return monitor.getRecentEventsSnapshot();
    }

    @Override
    public void setStreamingEnabled(boolean enabled) throws RemoteException {
        monitor.setStreamingEnabled(enabled);
        multicast.broadcastEvent("STREAM_STATUS", enabled ? "ONLINE" : "PAUSED");
    }

    @Override
    public String triggerConvertLocalFile(String filePath, String title) throws RemoteException {
        try {
            Path p = Paths.get(filePath);
            VideoInfo info = transcoder.submitConversion(p, title, false);
            return "OK:" + info.getId() + " - Đã đưa vào hàng đợi chuyển đổi.";
        } catch (Exception e) {
            return "ERROR:" + e.getMessage();
        }
    }

    @Override
    public boolean deleteVideo(String videoId) throws RemoteException {
        boolean ok = repository.delete(videoId);
        if (ok) {
            monitor.recordEvent("CONTROL", "RMI Admin đã xóa video id=" + videoId);
            multicast.broadcastEvent("VIDEO_DELETED", videoId);
        }
        return ok;
    }

    @Override
    public void registerCallback(String adminName, AdminCallback callback) throws RemoteException {
        if (adminName != null && callback != null) {
            callbacks.put(adminName, callback);
            monitor.recordEvent("CONTROL", "RMI Admin \"" + adminName + "\" đã đăng ký nhận Callback.");
        }
    }

    @Override
    public void unregisterCallback(String adminName) throws RemoteException {
        if (adminName != null) {
            callbacks.remove(adminName);
            monitor.recordEvent("CONTROL", "RMI Admin \"" + adminName + "\" đã hủy đăng ký Callback.");
        }
    }
}

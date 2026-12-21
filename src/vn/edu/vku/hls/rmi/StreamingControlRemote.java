package vn.edu.vku.hls.rmi;

import vn.edu.vku.hls.model.ClientSessionInfo;
import vn.edu.vku.hls.model.ServerEvent;
import vn.edu.vku.hls.model.ServerStatus;
import vn.edu.vku.hls.model.VideoInfo;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Remote Interface cho phép Admin Client điều khiển và giám sát HLS Server từ xa qua Java RMI.
 */
public interface StreamingControlRemote extends Remote {
    ServerStatus getServerStatus() throws RemoteException;
    List<VideoInfo> listVideos() throws RemoteException;
    List<ClientSessionInfo> getClients() throws RemoteException;
    List<ServerEvent> getRecentEvents() throws RemoteException;

    void setStreamingEnabled(boolean enabled) throws RemoteException;
    String triggerConvertLocalFile(String filePath, String title) throws RemoteException;
    boolean deleteVideo(String videoId) throws RemoteException;

    void registerCallback(String adminName, AdminCallback callback) throws RemoteException;
    void unregisterCallback(String adminName) throws RemoteException;
}

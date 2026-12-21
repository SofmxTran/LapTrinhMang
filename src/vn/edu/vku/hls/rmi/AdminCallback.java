package vn.edu.vku.hls.rmi;

import vn.edu.vku.hls.model.ServerEvent;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * Giao tiếp Callback phía Admin Client (Bài 8 - Truyền đối tượng theo tham chiếu).
 * Server gọi ngược về client để đẩy thông báo thời gian thực khi có sự kiện mới.
 */
public interface AdminCallback extends Remote {
    void onServerEvent(ServerEvent event) throws RemoteException;
}

package vn.edu.vku.hls.model;

import java.io.Serializable;

/**
 * Thông tin phiên kết nối của một Client HTTP (IP, Port, lưu lượng, request gần nhất).
 */
public class ClientSessionInfo implements Serializable {
    private static final long serialVersionUID = 1L;

    private String ip;
    private int lastPort;
    private String lastMethod;
    private String lastPath;
    private int lastStatusCode;
    private long requestCount;
    private long bytesSent;
    private long lastSeenEpochMs;
    private String lastSeenFormatted;
    private String userAgent;

    public ClientSessionInfo() {
    }

    public ClientSessionInfo(String ip, int lastPort, String userAgent) {
        this.ip = ip;
        this.lastPort = lastPort;
        this.userAgent = userAgent == null ? "" : userAgent;
    }

    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }

    public int getLastPort() { return lastPort; }
    public void setLastPort(int lastPort) { this.lastPort = lastPort; }

    public String getLastMethod() { return lastMethod; }
    public void setLastMethod(String lastMethod) { this.lastMethod = lastMethod; }

    public String getLastPath() { return lastPath; }
    public void setLastPath(String lastPath) { this.lastPath = lastPath; }

    public int getLastStatusCode() { return lastStatusCode; }
    public void setLastStatusCode(int lastStatusCode) { this.lastStatusCode = lastStatusCode; }

    public long getRequestCount() { return requestCount; }
    public void setRequestCount(long requestCount) { this.requestCount = requestCount; }

    public long getBytesSent() { return bytesSent; }
    public void setBytesSent(long bytesSent) { this.bytesSent = bytesSent; }

    public long getLastSeenEpochMs() { return lastSeenEpochMs; }
    public void setLastSeenEpochMs(long lastSeenEpochMs) { this.lastSeenEpochMs = lastSeenEpochMs; }

    public String getLastSeenFormatted() { return lastSeenFormatted; }
    public void setLastSeenFormatted(String lastSeenFormatted) { this.lastSeenFormatted = lastSeenFormatted; }

    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
}

package vn.edu.vku.hls.model;

import java.io.Serializable;

/**
 * Ảnh chụp (snapshot) trạng thái tổng thể của HLS Streaming Server.
 */
public class ServerStatus implements Serializable {
    private static final long serialVersionUID = 1L;

    private boolean streamingEnabled;
    private String advertiseHost;
    private int httpPort;
    private int rmiPort;
    private String multicastGroup;
    private int multicastPort;
    private int activeClientCount;
    private long totalClientCount;
    private long totalRequests;
    private long totalBytesSent;
    private long totalNotModifiedCount;
    private int videoCount;
    private int readyVideoCount;
    private long uptimeSeconds;
    private boolean ffmpegAvailable;

    public boolean isStreamingEnabled() { return streamingEnabled; }
    public void setStreamingEnabled(boolean streamingEnabled) { this.streamingEnabled = streamingEnabled; }

    public String getAdvertiseHost() { return advertiseHost; }
    public void setAdvertiseHost(String advertiseHost) { this.advertiseHost = advertiseHost; }

    public int getHttpPort() { return httpPort; }
    public void setHttpPort(int httpPort) { this.httpPort = httpPort; }

    public int getRmiPort() { return rmiPort; }
    public void setRmiPort(int rmiPort) { this.rmiPort = rmiPort; }

    public String getMulticastGroup() { return multicastGroup; }
    public void setMulticastGroup(String multicastGroup) { this.multicastGroup = multicastGroup; }

    public int getMulticastPort() { return multicastPort; }
    public void setMulticastPort(int multicastPort) { this.multicastPort = multicastPort; }

    public int getActiveClientCount() { return activeClientCount; }
    public void setActiveClientCount(int activeClientCount) { this.activeClientCount = activeClientCount; }

    public long getTotalClientCount() { return totalClientCount; }
    public void setTotalClientCount(long totalClientCount) { this.totalClientCount = totalClientCount; }

    public long getTotalRequests() { return totalRequests; }
    public void setTotalRequests(long totalRequests) { this.totalRequests = totalRequests; }

    public long getTotalBytesSent() { return totalBytesSent; }
    public void setTotalBytesSent(long totalBytesSent) { this.totalBytesSent = totalBytesSent; }

    public long getTotalNotModifiedCount() { return totalNotModifiedCount; }
    public void setTotalNotModifiedCount(long totalNotModifiedCount) { this.totalNotModifiedCount = totalNotModifiedCount; }

    public int getVideoCount() { return videoCount; }
    public void setVideoCount(int videoCount) { this.videoCount = videoCount; }

    public int getReadyVideoCount() { return readyVideoCount; }
    public void setReadyVideoCount(int readyVideoCount) { this.readyVideoCount = readyVideoCount; }

    public long getUptimeSeconds() { return uptimeSeconds; }
    public void setUptimeSeconds(long uptimeSeconds) { this.uptimeSeconds = uptimeSeconds; }

    public boolean isFfmpegAvailable() { return ffmpegAvailable; }
    public void setFfmpegAvailable(boolean ffmpegAvailable) { this.ffmpegAvailable = ffmpegAvailable; }
}

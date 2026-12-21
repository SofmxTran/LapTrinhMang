package vn.edu.vku.hls.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Thực thể lưu trữ thông tin metadata của một video trong hệ thống HLS.
 * Cài đặt Serializable để truyền theo tham trị qua Java RMI (Bài 8).
 */
public class VideoInfo implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";

    private String id;
    private String title;
    private String originalFileName;
    private String masterPlaylist;   // ví dụ: /videos/<id>/master.m3u8
    private String mediaType = "VIDEO";
    private String status;           // PROCESSING | READY | FAILED
    private double durationSec;
    private long sourceSizeBytes;
    private long hlsSizeBytes;
    private long views;
    private String createdAt;
    private String errorMessage;
    private List<String> qualities = new ArrayList<>();

    public VideoInfo() {
    }

    public VideoInfo(String id, String title, String originalFileName, String status, String createdAt) {
        this.id = id;
        this.title = title;
        this.originalFileName = originalFileName;
        this.status = status;
        this.createdAt = createdAt;
        this.masterPlaylist = "/videos/" + id + "/master.m3u8";
        this.errorMessage = "";
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getOriginalFileName() { return originalFileName; }
    public void setOriginalFileName(String originalFileName) { this.originalFileName = originalFileName; }

    public String getMasterPlaylist() { return masterPlaylist; }
    public void setMasterPlaylist(String masterPlaylist) { this.masterPlaylist = masterPlaylist; }

    public String getMediaType() { return mediaType; }
    public void setMediaType(String mediaType) {
        this.mediaType = "AUDIO".equalsIgnoreCase(mediaType) ? "AUDIO" : "VIDEO";
    }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public double getDurationSec() { return durationSec; }
    public void setDurationSec(double durationSec) { this.durationSec = durationSec; }

    public long getSourceSizeBytes() { return sourceSizeBytes; }
    public void setSourceSizeBytes(long sourceSizeBytes) { this.sourceSizeBytes = sourceSizeBytes; }

    public long getHlsSizeBytes() { return hlsSizeBytes; }
    public void setHlsSizeBytes(long hlsSizeBytes) { this.hlsSizeBytes = hlsSizeBytes; }

    public long getViews() { return views; }
    public void setViews(long views) { this.views = views; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage == null ? "" : errorMessage; }

    public List<String> getQualities() { return qualities; }
    public void setQualities(List<String> qualities) {
        this.qualities = qualities == null ? new ArrayList<>() : new ArrayList<>(qualities);
    }

    @Override
    public String toString() {
        return String.format("[%s] %s (%s) - %.1fs - %d views", id, title, status, durationSec, views);
    }
}

package vn.edu.vku.hls.model;

import java.io.Serializable;

/**
 * Sự kiện hệ thống dùng để đẩy qua Java RMI Callback và lưu nhật ký trên Server.
 */
public class ServerEvent implements Serializable {
    private static final long serialVersionUID = 1L;

    private String timestamp;
    private String type;     // HTTP | UPLOAD | TRANSCODE | CONTROL | SYSTEM
    private String message;

    public ServerEvent() {
    }

    public ServerEvent(String timestamp, String type, String message) {
        this.timestamp = timestamp;
        this.type = type;
        this.message = message;
    }

    public String getTimestamp() { return timestamp; }
    public String getType() { return type; }
    public String getMessage() { return message; }

    @Override
    public String toString() {
        return "[" + timestamp + "] [" + type + "] " + message;
    }
}

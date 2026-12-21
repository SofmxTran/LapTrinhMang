package vn.edu.vku.hls.server;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Biểu diễn bản tin HTTP Request sau khi phân tích từ luồng TCP InputStream.
 */
public class HttpRequest {
    private final String method;
    private final String rawTarget;
    private final String path;
    private final String httpVersion;
    private final Map<String, String> queryParams = new LinkedHashMap<>();
    private final Map<String, String> headers = new LinkedHashMap<>(); // key chữ thường

    public HttpRequest(String method, String rawTarget, String path, String httpVersion) {
        this.method = method;
        this.rawTarget = rawTarget;
        this.path = path;
        this.httpVersion = httpVersion;
    }

    public String getMethod() { return method; }
    public String getRawTarget() { return rawTarget; }
    public String getPath() { return path; }
    public String getHttpVersion() { return httpVersion; }
    public Map<String, String> getQueryParams() { return queryParams; }
    public Map<String, String> getHeaders() { return headers; }

    public String getHeader(String name) {
        return headers.getOrDefault(name.toLowerCase(), null);
    }

    public long getContentLength() {
        String val = getHeader("content-length");
        if (val == null || val.isBlank()) return 0L;
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}

package vn.edu.vku.hls.server;

import vn.edu.vku.hls.data.JsonUtil;
import vn.edu.vku.hls.data.VideoRepository;
import vn.edu.vku.hls.model.VideoInfo;
import vn.edu.vku.hls.service.MulticastDiscoveryService;
import vn.edu.vku.hls.service.ServerMonitorService;
import vn.edu.vku.hls.service.TranscodingService;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Worker Thread xử lý một kết nối TCP Client theo giao thức HTTP/1.1 (RFC 9110 / RFC 9112).
 * Hỗ trợ đầy đủ:
 *  - GET, HEAD, POST, OPTIONS (CORS)
 *  - Conditional GET: Last-Modified / If-Modified-Since & ETag / If-None-Match -> 304 Not Modified
 *  - Streaming tệp HLS (.m3u8 MIME application/vnd.apple.mpegurl, .ts MIME video/mp2t)
 *  - Upload video qua POST multipart/form-data (stream trực tiếp ra đĩa) hoặc POST binary raw
 *  - REST API nội bộ cho Web Player & Monitor Dashboard
 */
public class HttpConnectionHandler implements Runnable {
    private static final int MAX_LINE_BYTES = 8192;
    private static final int MAX_HEADERS = 100;
    private static final long MAX_UPLOAD_BYTES = 5L * 1024L * 1024L * 1024L;
    private static final long MAX_MULTIPART_OVERHEAD_BYTES = 1024L * 1024L;
    private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter.RFC_1123_DATE_TIME;

    private final Socket socket;
    private final Path staticDir;
    private final Path uploadDir;
    private final VideoRepository repository;
    private final TranscodingService transcoder;
    private final ServerMonitorService monitor;
    private final MulticastDiscoveryService multicast;

    public HttpConnectionHandler(Socket socket,
                                 Path staticDir,
                                 Path uploadDir,
                                 VideoRepository repository,
                                 TranscodingService transcoder,
                                 ServerMonitorService monitor,
                                 MulticastDiscoveryService multicast) {
        this.socket = socket;
        this.staticDir = staticDir.toAbsolutePath().normalize();
        this.uploadDir = uploadDir.toAbsolutePath().normalize();
        this.repository = repository;
        this.transcoder = transcoder;
        this.monitor = monitor;
        this.multicast = multicast;
    }

    @Override
    public void run() {
        String clientIp = socket.getInetAddress().getHostAddress();
        int clientPort = socket.getPort();
        String method = "-";
        String path = "-";
        String userAgent = "";

        try (Socket s = this.socket;
             BufferedInputStream in = new BufferedInputStream(s.getInputStream());
             BufferedOutputStream out = new BufferedOutputStream(s.getOutputStream())) {

            s.setSoTimeout(30_000);
            try {
                HttpRequest req = readRequest(in);
                if (req == null) return;

                method = req.getMethod();
                path = req.getPath();
                userAgent = Optional.ofNullable(req.getHeader("user-agent")).orElse("");

                // Xử lý CORS preflight OPTIONS
                if ("OPTIONS".equalsIgnoreCase(method)) {
                    sendText(out, 204, "No Content", "text/plain", new byte[0], true, Map.of(
                            "Access-Control-Allow-Methods", "GET, HEAD, POST, DELETE, OPTIONS",
                            "Access-Control-Allow-Headers", "Content-Type, If-Modified-Since, If-None-Match"
                    ));
                    return;
                }

                // Điều tuyến REST API
                if (path.startsWith("/api/")) {
                    handleApi(req, in, out, clientIp, clientPort, userAgent);
                    return;
                }

                // Chỉ cho phép GET hoặc HEAD đối với tài nguyên tĩnh & luồng HLS
                if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
                    byte[] body = JsonUtil.toMessageJson(false, "Phương thức không được hỗ trợ: " + method)
                            .getBytes(StandardCharsets.UTF_8);
                    sendText(out, 405, "Method Not Allowed", "application/json; charset=UTF-8", body, false,
                            Map.of("Allow", "GET, HEAD, OPTIONS"));
                    monitor.recordRequest(clientIp, clientPort, method, path, 405, body.length, userAgent, false);
                    return;
                }

                handleStaticOrHls(req, out, clientIp, clientPort, userAgent);

            } catch (IllegalArgumentException e) {
                byte[] body = JsonUtil.toMessageJson(false, "400 Bad Request: " + e.getMessage())
                        .getBytes(StandardCharsets.UTF_8);
                sendText(out, 400, "Bad Request", "application/json; charset=UTF-8", body, false, Map.of());
                monitor.recordRequest(clientIp, clientPort, method, path, 400, body.length, userAgent, false);
            } catch (Exception e) {
                byte[] body = JsonUtil.toMessageJson(false, "500 Internal Server Error: " + e.getMessage())
                        .getBytes(StandardCharsets.UTF_8);
                sendText(out, 500, "Internal Server Error", "application/json; charset=UTF-8", body, false, Map.of());
                monitor.recordRequest(clientIp, clientPort, method, path, 500, body.length, userAgent, false);
            }
        } catch (IOException ignored) {
            // Client ngắt kết nối đột ngột hoặc hết timeout
        }
    }

    private void handleApi(HttpRequest req, InputStream in, OutputStream out,
                           String ip, int port, String ua) throws IOException {
        String method = req.getMethod().toUpperCase();
        String path = req.getPath();
        boolean isHead = "HEAD".equals(method);

        if ("/api/videos".equals(path) && ("GET".equals(method) || isHead)) {
            byte[] body = JsonUtil.toVideoListJson(repository.findAll()).getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, isHead,
                    Map.of("Cache-Control", "no-store"));
            monitor.recordRequest(ip, port, method, path, 200, isHead ? 0 : body.length, ua, false);
            return;
        }

        if ("/api/status".equals(path) && ("GET".equals(method) || isHead)) {
            byte[] body = JsonUtil.toJson(monitor.getStatusSnapshot()).getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, isHead,
                    Map.of("Cache-Control", "no-store"));
            monitor.recordRequest(ip, port, method, path, 200, isHead ? 0 : body.length, ua, false);
            return;
        }

        if ("/api/clients".equals(path) && ("GET".equals(method) || isHead)) {
            byte[] body = JsonUtil.toClientListJson(monitor.getClientsSnapshot()).getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, isHead,
                    Map.of("Cache-Control", "no-store"));
            monitor.recordRequest(ip, port, method, path, 200, isHead ? 0 : body.length, ua, false);
            return;
        }

        if ("/api/events".equals(path) && ("GET".equals(method) || isHead)) {
            byte[] body = JsonUtil.toEventListJson(monitor.getRecentEventsSnapshot()).getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, isHead,
                    Map.of("Cache-Control", "no-store"));
            monitor.recordRequest(ip, port, method, path, 200, isHead ? 0 : body.length, ua, false);
            return;
        }

        if ("/api/upload".equals(path) && "POST".equals(method)) {
            handleUpload(req, in, out, ip, port, ua);
            return;
        }

        if (path.startsWith("/api/videos/") && path.endsWith("/view") && "POST".equals(method)) {
            String id = path.substring("/api/videos/".length(), path.length() - "/view".length());
            repository.incrementViews(id);
            byte[] body = JsonUtil.toMessageJson(true, "Đã cộng lượt xem").getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, false, Map.of());
            monitor.recordRequest(ip, port, method, path, 200, body.length, ua, false);
            return;
        }

        if (path.startsWith("/api/videos/") && "DELETE".equals(method)) {
            String id = path.substring("/api/videos/".length());
            boolean deleted = repository.delete(id);
            if (deleted) {
                monitor.recordEvent("CONTROL", "Đã xóa video qua HTTP DELETE: " + id);
                multicast.broadcastEvent("VIDEO_DELETED", id);
                byte[] body = JsonUtil.toMessageJson(true, "Đã xóa video " + id).getBytes(StandardCharsets.UTF_8);
                sendText(out, 200, "OK", "application/json; charset=UTF-8", body, false, Map.of());
                monitor.recordRequest(ip, port, method, path, 200, body.length, ua, false);
            } else {
                byte[] body = JsonUtil.toMessageJson(false, "Không tìm thấy video: " + id).getBytes(StandardCharsets.UTF_8);
                sendText(out, 404, "Not Found", "application/json; charset=UTF-8", body, false, Map.of());
                monitor.recordRequest(ip, port, method, path, 404, body.length, ua, false);
            }
            return;
        }

        if ("/api/control/pause".equals(path) && "POST".equals(method)) {
            monitor.setStreamingEnabled(false);
            multicast.broadcastEvent("STREAM_STATUS", "PAUSED");
            byte[] body = JsonUtil.toMessageJson(true, "Đã tạm dừng streaming").getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, false, Map.of());
            monitor.recordRequest(ip, port, method, path, 200, body.length, ua, false);
            return;
        }

        if ("/api/control/resume".equals(path) && "POST".equals(method)) {
            monitor.setStreamingEnabled(true);
            multicast.broadcastEvent("STREAM_STATUS", "ONLINE");
            byte[] body = JsonUtil.toMessageJson(true, "Đã khôi phục streaming").getBytes(StandardCharsets.UTF_8);
            sendText(out, 200, "OK", "application/json; charset=UTF-8", body, false, Map.of());
            monitor.recordRequest(ip, port, method, path, 200, body.length, ua, false);
            return;
        }

        byte[] nf = JsonUtil.toMessageJson(false, "API không tồn tại: " + path).getBytes(StandardCharsets.UTF_8);
        sendText(out, 404, "Not Found", "application/json; charset=UTF-8", nf, isHead, Map.of());
        monitor.recordRequest(ip, port, method, path, 404, isHead ? 0 : nf.length, ua, false);
    }

    private void handleUpload(HttpRequest req, InputStream in, OutputStream out,
                              String ip, int port, String ua) throws IOException {
        long contentLength = req.getContentLength();
        String contentType = Optional.ofNullable(req.getHeader("content-type")).orElse("");
        boolean multipart = contentType.toLowerCase().contains("multipart/form-data");
        long maxRequestBytes = MAX_UPLOAD_BYTES + (multipart ? MAX_MULTIPART_OVERHEAD_BYTES : 0);
        if (contentLength <= 0 || contentLength > maxRequestBytes) {
            int statusCode = contentLength > maxRequestBytes ? 413 : 400;
            String statusText = statusCode == 413 ? "Payload Too Large" : "Bad Request";
            byte[] body = JsonUtil.toMessageJson(false,
                    contentLength > maxRequestBytes
                            ? "Dung lượng upload vượt quá giới hạn 5 GB."
                            : "Content-Length không hợp lệ.")
                    .getBytes(StandardCharsets.UTF_8);
            sendText(out, statusCode, statusText, "application/json; charset=UTF-8", body, false, Map.of());
            monitor.recordRequest(ip, port, "POST", req.getPath(), statusCode, body.length, ua, false);
            return;
        }

        Path uploadedFile;
        String title;

        if (multipart) {
            String boundary = MultipartParser.extractBoundary(contentType);
            if (boundary == null || boundary.isBlank()) {
                byte[] body = JsonUtil.toMessageJson(false, "Thiếu boundary trong multipart/form-data.")
                        .getBytes(StandardCharsets.UTF_8);
                sendText(out, 400, "Bad Request", "application/json; charset=UTF-8", body, false, Map.of());
                monitor.recordRequest(ip, port, "POST", req.getPath(), 400, body.length, ua, false);
                return;
            }
            MultipartParser.Result parsed = MultipartParser.parse(in, contentLength, boundary, uploadDir);
            uploadedFile = parsed.uploadedFile;
            title = parsed.fields.getOrDefault("title", parsed.originalFilename);
        } else {
            // Hỗ trợ POST raw binary (vd: curl --data-binary @video.mp4)
            Files.createDirectories(uploadDir);
            String filename = req.getQueryParams().getOrDefault("filename", "video.mp4");
            title = req.getQueryParams().getOrDefault("title", filename);
            uploadedFile = uploadDir.resolve("raw_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".mp4");
            long remaining = contentLength;
            byte[] buffer = new byte[65536];
            try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(uploadedFile))) {
                while (remaining > 0) {
                    int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                    if (n == -1) break;
                    fos.write(buffer, 0, n);
                    remaining -= n;
                }
            }
        }

        if (uploadedFile == null || !Files.exists(uploadedFile) || Files.size(uploadedFile) == 0) {
            byte[] body = JsonUtil.toMessageJson(false, "Không nhận được dữ liệu video hợp lệ.")
                    .getBytes(StandardCharsets.UTF_8);
            sendText(out, 400, "Bad Request", "application/json; charset=UTF-8", body, false, Map.of());
            monitor.recordRequest(ip, port, "POST", req.getPath(), 400, body.length, ua, false);
            return;
        }

        if (Files.size(uploadedFile) > MAX_UPLOAD_BYTES) {
            Files.deleteIfExists(uploadedFile);
            byte[] body = JsonUtil.toMessageJson(false, "Dung lượng file vượt quá giới hạn 5 GB.")
                    .getBytes(StandardCharsets.UTF_8);
            sendText(out, 413, "Payload Too Large", "application/json; charset=UTF-8", body, false, Map.of());
            monitor.recordRequest(ip, port, "POST", req.getPath(), 413, body.length, ua, false);
            return;
        }

        VideoInfo info = transcoder.submitConversion(uploadedFile, title, true);
        String json = "{\"ok\":true,\"video\":" + JsonUtil.toJson(info) + "}";
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        sendText(out, 202, "Accepted", "application/json; charset=UTF-8", body, false, Map.of());
        monitor.recordRequest(ip, port, "POST", req.getPath(), 202, body.length, ua, false);
    }

    private void handleStaticOrHls(HttpRequest req, OutputStream out,
                                   String ip, int port, String ua) throws IOException {
        String method = req.getMethod().toUpperCase();
        boolean isHead = "HEAD".equals(method);
        String requestPath = req.getPath();
        if ("/".equals(requestPath)) requestPath = "/index.html";

        // Bảo mật: ngăn chặn tấn công Path Traversal (../)
        if (requestPath.contains("\\") || requestPath.contains("\0")) {
            throw new IllegalArgumentException("Đường dẫn chứa ký tự không hợp lệ.");
        }
        String rel = requestPath.startsWith("/") ? requestPath.substring(1) : requestPath;
        Path filePath = staticDir.resolve(rel).normalize();
        if (!filePath.startsWith(staticDir) || !Files.exists(filePath) || Files.isDirectory(filePath)) {
            byte[] body = "404 Not Found".getBytes(StandardCharsets.UTF_8);
            sendText(out, 404, "Not Found", "text/plain; charset=UTF-8", body, isHead, Map.of());
            monitor.recordRequest(ip, port, method, requestPath, 404, isHead ? 0 : body.length, ua, false);
            return;
        }

        String lowerName = filePath.getFileName().toString().toLowerCase();
        boolean isSegment = lowerName.endsWith(".ts");
        boolean isManifest = lowerName.endsWith(".m3u8");

        // Nếu Admin tạm dừng streaming qua RMI/API thì chặn tải segment .ts với HTTP 503
        if (isSegment && !monitor.isStreamingEnabled()) {
            byte[] body = "Streaming tạm dừng bởi Quản trị viên.".getBytes(StandardCharsets.UTF_8);
            sendText(out, 503, "Service Unavailable", "text/plain; charset=UTF-8", body, isHead,
                    Map.of("Retry-After", "3"));
            monitor.recordRequest(ip, port, method, requestPath, 503, isHead ? 0 : body.length, ua, true);
            return;
        }

        long fileSize = Files.size(filePath);
        long lastModMs = Files.getLastModifiedTime(filePath).toMillis();
        long lastModSec = lastModMs / 1000L;
        String lastModifiedHeader = HTTP_DATE.format(Instant.ofEpochSecond(lastModSec).atZone(ZoneOffset.UTC));
        String eTag = "\"" + fileSize + "-" + lastModSec + "\"";
        String contentType = getMimeType(lowerName);
        String cacheControl = isManifest ? "no-cache" : (isSegment ? "public, max-age=3600" : "no-cache");

        // Conditional GET (RFC 9110): kiểm tra If-None-Match hoặc If-Modified-Since -> trả về 304
        String ifNoneMatch = req.getHeader("if-none-match");
        String ifModifiedSince = req.getHeader("if-modified-since");
        boolean notModified = false;
        if (ifNoneMatch != null && ifNoneMatch.trim().equals(eTag)) {
            notModified = true;
        } else if (ifModifiedSince != null) {
            try {
                long imsSec = ZonedDateTime.parse(ifModifiedSince.trim(), HTTP_DATE).toEpochSecond();
                if (imsSec >= lastModSec) {
                    notModified = true;
                }
            } catch (Exception ignored) {
            }
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", contentType);
        headers.put("Last-Modified", lastModifiedHeader);
        headers.put("ETag", eTag);
        headers.put("Cache-Control", cacheControl);
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Access-Control-Expose-Headers", "Content-Type, Content-Length, Last-Modified, ETag");

        if (notModified) {
            writeStatusAndHeaders(out, 304, "Not Modified", headers, null);
            out.flush();
            monitor.recordRequest(ip, port, method, requestPath, 304, 0, ua, isSegment || isManifest);
            return;
        }

        writeStatusAndHeaders(out, 200, "OK", headers, fileSize);
        long bytesSent = 0L;
        if (!isHead) {
            byte[] buffer = new byte[65536];
            try (InputStream fis = new BufferedInputStream(Files.newInputStream(filePath))) {
                int n;
                while ((n = fis.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    bytesSent += n;
                }
            }
        }
        out.flush();
        monitor.recordRequest(ip, port, method, requestPath, 200, bytesSent, ua, isSegment || isManifest);
    }

    private HttpRequest readRequest(InputStream in) throws IOException {
        String requestLine = readLineCrlf(in);
        if (requestLine == null || requestLine.isEmpty()) return null;

        String[] parts = requestLine.split(" ");
        if (parts.length < 3) {
            throw new IllegalArgumentException("Request-Line không đúng định dạng HTTP/1.1.");
        }
        String method = parts[0].trim();
        String rawTarget = parts[1].trim();
        String version = parts[2].trim();

        String rawPath = rawTarget;
        String queryStr = "";
        int qIdx = rawTarget.indexOf('?');
        if (qIdx >= 0) {
            rawPath = rawTarget.substring(0, qIdx);
            queryStr = rawTarget.substring(qIdx + 1);
        }
        String decodedPath = URLDecoder.decode(rawPath.replace("+", "%2B"), StandardCharsets.UTF_8);
        HttpRequest req = new HttpRequest(method, rawTarget, decodedPath, version);

        if (!queryStr.isEmpty()) {
            for (String pair : queryStr.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                    String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                    req.getQueryParams().put(k, v);
                }
            }
        }

        int headerCount = 0;
        while (true) {
            String line = readLineCrlf(in);
            if (line == null || line.isEmpty()) break;
            if (++headerCount > MAX_HEADERS) {
                throw new IllegalArgumentException("Quá nhiều HTTP headers.");
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("Header không hợp lệ: " + line);
            }
            String name = line.substring(0, colon).trim().toLowerCase();
            String value = line.substring(colon + 1).trim();
            req.getHeaders().put(name, value);
        }
        return req;
    }

    private String readLineCrlf(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = -1;
        while (true) {
            int b = in.read();
            if (b == -1) {
                return baos.size() == 0 ? null : baos.toString(StandardCharsets.ISO_8859_1);
            }
            if (b == '\n') {
                byte[] arr = baos.toByteArray();
                int len = (prev == '\r' && arr.length > 0) ? arr.length - 1 : arr.length;
                return new String(arr, 0, len, StandardCharsets.ISO_8859_1);
            }
            if (baos.size() >= MAX_LINE_BYTES) {
                throw new IllegalArgumentException("Dòng HTTP quá dài.");
            }
            baos.write(b);
            prev = b;
        }
    }

    private void sendText(OutputStream out, int code, String reason, String contentType,
                          byte[] body, boolean headOnly, Map<String, String> extraHeaders) throws IOException {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", contentType);
        headers.put("Access-Control-Allow-Origin", "*");
        headers.putAll(extraHeaders);
        writeStatusAndHeaders(out, code, reason, headers, code == 204 ? null : (long) body.length);
        if (!headOnly && code != 204 && body.length > 0) {
            out.write(body);
        }
        out.flush();
    }

    private void writeStatusAndHeaders(OutputStream out, int code, String reason,
                                       Map<String, String> headers, Long contentLength) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Date: ").append(HTTP_DATE.format(ZonedDateTime.now(ZoneOffset.UTC))).append("\r\n");
        sb.append("Server: VKU-HLS-JavaServer/2.0\r\n");
        for (Map.Entry<String, String> e : headers.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        if (contentLength != null) {
            sb.append("Content-Length: ").append(contentLength).append("\r\n");
        }
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private String getMimeType(String lowerName) {
        if (lowerName.endsWith(".m3u8")) return "application/vnd.apple.mpegurl";
        if (lowerName.endsWith(".ts")) return "video/mp2t";
        if (lowerName.endsWith(".html") || lowerName.endsWith(".htm")) return "text/html; charset=UTF-8";
        if (lowerName.endsWith(".js")) return "application/javascript; charset=UTF-8";
        if (lowerName.endsWith(".css")) return "text/css; charset=UTF-8";
        if (lowerName.endsWith(".json")) return "application/json; charset=UTF-8";
        if (lowerName.endsWith(".png")) return "image/png";
        if (lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")) return "image/jpeg";
        if (lowerName.endsWith(".svg")) return "image/svg+xml";
        if (lowerName.endsWith(".ico")) return "image/x-icon";
        if (lowerName.endsWith(".mp4")) return "video/mp4";
        return "application/octet-stream";
    }
}

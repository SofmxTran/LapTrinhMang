package vn.edu.vku.hls.data;

import vn.edu.vku.hls.model.ClientSessionInfo;
import vn.edu.vku.hls.model.ServerEvent;
import vn.edu.vku.hls.model.ServerStatus;
import vn.edu.vku.hls.model.VideoInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Tiện ích serialize/deserialize JSON thuần Java (không phụ thuộc thư viện ngoài).
 * Đảm bảo dự án biên dịch trực tiếp bằng javac trên mọi phiên bản JDK 17+.
 */
public final class JsonUtil {
    private JsonUtil() {}

    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    public static String quote(String s) {
        return "\"" + escape(s) + "\"";
    }

    public static String toJson(VideoInfo v) {
        StringBuilder q = new StringBuilder("[");
        List<String> quals = v.getQualities();
        for (int i = 0; i < quals.size(); i++) {
            if (i > 0) q.append(",");
            q.append(quote(quals.get(i)));
        }
        q.append("]");
        return "{"
                + "\"id\":" + quote(v.getId()) + ","
                + "\"title\":" + quote(v.getTitle()) + ","
                + "\"originalFileName\":" + quote(v.getOriginalFileName()) + ","
                + "\"masterPlaylist\":" + quote(v.getMasterPlaylist()) + ","
                + "\"mediaType\":" + quote(v.getMediaType()) + ","
                + "\"status\":" + quote(v.getStatus()) + ","
                + "\"durationSec\":" + String.format(Locale.ROOT, "%.2f", v.getDurationSec()) + ","
                + "\"sourceSizeBytes\":" + v.getSourceSizeBytes() + ","
                + "\"hlsSizeBytes\":" + v.getHlsSizeBytes() + ","
                + "\"views\":" + v.getViews() + ","
                + "\"createdAt\":" + quote(v.getCreatedAt()) + ","
                + "\"errorMessage\":" + quote(v.getErrorMessage()) + ","
                + "\"qualities\":" + q
                + "}";
    }

    public static String toVideoListJson(List<VideoInfo> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(",\n  ");
            sb.append(toJson(list.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toJson(ClientSessionInfo c) {
        return "{"
                + "\"ip\":" + quote(c.getIp()) + ","
                + "\"lastPort\":" + c.getLastPort() + ","
                + "\"lastMethod\":" + quote(c.getLastMethod()) + ","
                + "\"lastPath\":" + quote(c.getLastPath()) + ","
                + "\"lastStatusCode\":" + c.getLastStatusCode() + ","
                + "\"requestCount\":" + c.getRequestCount() + ","
                + "\"bytesSent\":" + c.getBytesSent() + ","
                + "\"lastSeenFormatted\":" + quote(c.getLastSeenFormatted()) + ","
                + "\"userAgent\":" + quote(c.getUserAgent())
                + "}";
    }

    public static String toClientListJson(List<ClientSessionInfo> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(toJson(list.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toJson(ServerStatus s) {
        return "{"
                + "\"streamingEnabled\":" + s.isStreamingEnabled() + ","
                + "\"advertiseHost\":" + quote(s.getAdvertiseHost()) + ","
                + "\"httpPort\":" + s.getHttpPort() + ","
                + "\"rmiPort\":" + s.getRmiPort() + ","
                + "\"multicastGroup\":" + quote(s.getMulticastGroup()) + ","
                + "\"multicastPort\":" + s.getMulticastPort() + ","
                + "\"activeClientCount\":" + s.getActiveClientCount() + ","
                + "\"totalClientCount\":" + s.getTotalClientCount() + ","
                + "\"totalRequests\":" + s.getTotalRequests() + ","
                + "\"totalBytesSent\":" + s.getTotalBytesSent() + ","
                + "\"totalNotModifiedCount\":" + s.getTotalNotModifiedCount() + ","
                + "\"videoCount\":" + s.getVideoCount() + ","
                + "\"readyVideoCount\":" + s.getReadyVideoCount() + ","
                + "\"uptimeSeconds\":" + s.getUptimeSeconds() + ","
                + "\"ffmpegAvailable\":" + s.isFfmpegAvailable()
                + "}";
    }

    public static String toEventListJson(List<ServerEvent> events) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < events.size(); i++) {
            ServerEvent e = events.get(i);
            if (i > 0) sb.append(",");
            sb.append("{")
              .append("\"timestamp\":").append(quote(e.getTimestamp())).append(",")
              .append("\"type\":").append(quote(e.getType())).append(",")
              .append("\"message\":").append(quote(e.getMessage()))
              .append("}");
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toMessageJson(boolean ok, String message) {
        return "{\"ok\":" + ok + ",\"message\":" + quote(message) + "}";
    }

    // ---------- Minimal Recursive-Descent JSON Parser ----------

    public static List<VideoInfo> parseVideoList(String json) {
        List<VideoInfo> result = new ArrayList<>();
        if (json == null || json.isBlank()) return result;
        Parser p = new Parser(json);
        Object root = p.parseValue();
        if (root instanceof List<?> rawList) {
            for (Object item : rawList) {
                if (item instanceof Map<?, ?> map) {
                    VideoInfo v = new VideoInfo();
                    v.setId(asString(map.get("id")));
                    v.setTitle(asString(map.get("title")));
                    v.setOriginalFileName(asString(map.get("originalFileName")));
                    v.setMasterPlaylist(asString(map.get("masterPlaylist")));
                    if (map.containsKey("mediaType")) {
                        v.setMediaType(asString(map.get("mediaType")));
                    }
                    v.setStatus(asString(map.get("status")));
                    v.setDurationSec(asDouble(map.get("durationSec")));
                    v.setSourceSizeBytes(asLong(map.get("sourceSizeBytes")));
                    v.setHlsSizeBytes(asLong(map.get("hlsSizeBytes")));
                    v.setViews(asLong(map.get("views")));
                    v.setCreatedAt(asString(map.get("createdAt")));
                    v.setErrorMessage(asString(map.get("errorMessage")));
                    Object quals = map.get("qualities");
                    if (quals instanceof List<?> qList) {
                        List<String> qStrings = new ArrayList<>();
                        for (Object q : qList) {
                            if (q != null) qStrings.add(q.toString());
                        }
                        v.setQualities(qStrings);
                    }
                    if (v.getId() != null && !v.getId().isBlank()) {
                        result.add(v);
                    }
                }
            }
        }
        return result;
    }

    private static String asString(Object o) {
        return o == null ? "" : o.toString();
    }

    private static double asDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
        }
        return 0.0;
    }

    private static long asLong(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s) {
            try { return Long.parseLong(s); } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        private void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }

        Object parseValue() {
            skipWs();
            if (pos >= s.length()) return null;
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> { pos += 4; yield Boolean.TRUE; }
                case 'f' -> { pos += 5; yield Boolean.FALSE; }
                case 'n' -> { pos += 4; yield null; }
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
            while (pos < s.length()) {
                skipWs();
                String key = parseString();
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ':') pos++;
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else {
                    if (pos < s.length() && s.charAt(pos) == '}') pos++;
                    break;
                }
            }
            return map;
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
            while (pos < s.length()) {
                list.add(parseValue());
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else {
                    if (pos < s.length() && s.charAt(pos) == ']') pos++;
                    break;
                }
            }
            return list;
        }

        private String parseString() {
            if (pos >= s.length() || s.charAt(pos) != '"') return "";
            pos++; // opening '"'
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') break;
                if (c == '\\' && pos < s.length()) {
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 <= s.length()) {
                                String hex = s.substring(pos, pos + 4);
                                sb.append((char) Integer.parseInt(hex, 16));
                                pos += 4;
                            }
                        }
                        default -> sb.append(esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private Number parseNumber() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    pos++;
                } else {
                    break;
                }
            }
            String token = s.substring(start, pos);
            if (token.isEmpty()) return 0;
            if (token.contains(".") || token.contains("e") || token.contains("E")) {
                return Double.parseDouble(token);
            }
            return Long.parseLong(token);
        }
    }
}

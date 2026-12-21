package vn.edu.vku.hls.server;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Bộ phân tích multipart/form-data theo luồng byte (streaming).
 * Ghi trực tiếp nội dung file video tải lên ra đĩa nhằm tránh tràn bộ nhớ RAM (OutOfMemoryError).
 */
public final class MultipartParser {
    private static final int BUFFER_SIZE = 65536;
    private static final int MAX_HEADER_BYTES = 16384;
    private static final int MAX_FIELD_BYTES = 65536;

    public static class Result {
        public final Map<String, String> fields = new LinkedHashMap<>();
        public Path uploadedFile;
        public String originalFilename;
    }

    private MultipartParser() {}

    public static String extractBoundary(String contentType) {
        if (contentType == null) return null;
        for (String part : contentType.split(";")) {
            String trimmed = part.trim();
            if (trimmed.toLowerCase().startsWith("boundary=")) {
                String b = trimmed.substring("boundary=".length()).trim();
                if (b.startsWith("\"") && b.endsWith("\"") && b.length() >= 2) {
                    b = b.substring(1, b.length() - 1);
                }
                return b;
            }
        }
        return null;
    }

    public static Result parse(InputStream in, long contentLength, String boundary, Path uploadDir) throws IOException {
        Files.createDirectories(uploadDir);
        Result result = new Result();
        LimitedInputStream limIn = new LimitedInputStream(in, contentLength);
        byte[] startBoundary = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        byte[] nextBoundary = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        byte[] headerEnd = "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);

        SlidingBuffer sb = new SlidingBuffer(limIn, BUFFER_SIZE);

        // Bỏ qua phần preamble cho đến boundary đầu tiên
        if (!sb.skipUntil(startBoundary, null)) {
            throw new IOException("Không tìm thấy boundary mở đầu trong multipart/form-data.");
        }

        while (true) {
            sb.ensure(2);
            if (sb.len >= 2 && sb.buf[0] == '-' && sb.buf[1] == '-') {
                // Boundary kết thúc "--boundary--"
                break;
            }
            if (sb.len >= 2 && sb.buf[0] == '\r' && sb.buf[1] == '\n') {
                sb.consume(2);
            } else if (sb.len >= 1 && sb.buf[0] == '\n') {
                sb.consume(1);
            } else if (sb.len == 0) {
                break;
            }

            // Đọc header của part hiện tại
            ByteArrayOutputStream headerBytes = new ByteArrayOutputStream();
            if (!sb.skipUntil(headerEnd, headerBytes)) {
                break;
            }
            if (headerBytes.size() > MAX_HEADER_BYTES) {
                throw new IOException("Header của part quá lớn.");
            }

            String partHeader = headerBytes.toString(StandardCharsets.UTF_8);
            String fieldName = extractParam(partHeader, "name");
            String fileName = extractParam(partHeader, "filename");

            if (fileName != null && !fileName.isBlank()) {
                String safeExt = extractExtension(fileName);
                Path tmpFile = uploadDir.resolve("upload_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + safeExt);
                try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(tmpFile))) {
                    if (!sb.skipUntil(nextBoundary, fos)) {
                        Files.deleteIfExists(tmpFile);
                        throw new IOException("Dữ liệu file upload bị ngắt giữa chừng.");
                    }
                }
                result.uploadedFile = tmpFile;
                result.originalFilename = fileName;
            } else {
                ByteArrayOutputStream valOut = new ByteArrayOutputStream();
                if (!sb.skipUntil(nextBoundary, new CappedOutputStream(valOut, MAX_FIELD_BYTES))) {
                    throw new IOException("Dữ liệu trường form bị ngắt giữa chừng.");
                }
                if (fieldName != null) {
                    result.fields.put(fieldName, valOut.toString(StandardCharsets.UTF_8).trim());
                }
            }
        }
        return result;
    }

    private static String extractParam(String headers, String paramName) {
        String lower = headers.toLowerCase();
        String key = paramName.toLowerCase() + "=\"";
        int idx = lower.indexOf(key);
        if (idx < 0) return null;
        int start = idx + key.length();
        int end = headers.indexOf('"', start);
        if (end < 0) return null;
        return headers.substring(start, end);
    }

    private static String extractExtension(String filename) {
        String base = filename.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        int dot = base.lastIndexOf('.');
        if (dot >= 0 && dot < base.length() - 1) {
            String ext = base.substring(dot).toLowerCase().replaceAll("[^.a-z0-9]", "");
            if (ext.length() <= 6) return ext;
        }
        return ".mp4";
    }

    private static final class SlidingBuffer {
        final InputStream in;
        byte[] buf;
        int len = 0;

        SlidingBuffer(InputStream in, int initialCap) {
            this.in = in;
            this.buf = new byte[initialCap];
        }

        void ensure(int minBytes) throws IOException {
            if (minBytes > buf.length) {
                byte[] grown = new byte[Math.max(buf.length * 2, minBytes)];
                System.arraycopy(buf, 0, grown, 0, len);
                buf = grown;
            }
            while (len < minBytes) {
                int r = in.read(buf, len, buf.length - len);
                if (r == -1) break;
                len += r;
            }
        }

        void consume(int count) {
            int rem = len - count;
            if (rem > 0) {
                System.arraycopy(buf, count, buf, 0, rem);
            }
            len = Math.max(0, rem);
        }

        boolean skipUntil(byte[] needle, OutputStream sink) throws IOException {
            while (true) {
                int idx = indexOf(buf, len, needle);
                if (idx >= 0) {
                    if (sink != null && idx > 0) sink.write(buf, 0, idx);
                    consume(idx + needle.length);
                    return true;
                }
                int keep = Math.min(len, needle.length - 1);
                int flush = len - keep;
                if (flush > 0) {
                    if (sink != null) sink.write(buf, 0, flush);
                    consume(flush);
                }
                if (buf.length - len < 4096) {
                    byte[] grown = new byte[buf.length * 2];
                    System.arraycopy(buf, 0, grown, 0, len);
                    buf = grown;
                }
                int r = in.read(buf, len, buf.length - len);
                if (r == -1) {
                    return false;
                }
                len += r;
            }
        }

        private static int indexOf(byte[] hay, int hayLen, byte[] needle) {
            int max = hayLen - needle.length;
            outer:
            for (int i = 0; i <= max; i++) {
                for (int j = 0; j < needle.length; j++) {
                    if (hay[i + j] != needle[j]) continue outer;
                }
                return i;
            }
            return -1;
        }
    }

    private static final class LimitedInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        LimitedInputStream(InputStream delegate, long limit) {
            this.delegate = delegate;
            this.remaining = limit;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = delegate.read();
            if (b != -1) remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(b, off, toRead);
            if (n > 0) remaining -= n;
            return n;
        }
    }

    private static final class CappedOutputStream extends OutputStream {
        private final ByteArrayOutputStream delegate;
        private final int cap;

        CappedOutputStream(ByteArrayOutputStream delegate, int cap) {
            this.delegate = delegate;
            this.cap = cap;
        }

        @Override
        public void write(int b) {
            if (delegate.size() < cap) delegate.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            int allowed = Math.min(len, cap - delegate.size());
            if (allowed > 0) delegate.write(b, off, allowed);
        }
    }
}

package vn.edu.vku.hls.data;

import vn.edu.vku.hls.model.VideoInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Stream;

/**
 * Tầng dữ liệu (Data Tier - Bài 3): lưu trữ danh sách Video metadata bằng file JSON.
 * Sử dụng ReadWriteLock đảm bảo an toàn đa luồng khi nhiều Worker Thread đọc/ghi đồng thời.
 */
public class VideoRepository {
    private final Path dbFile;
    private final Path videoRootDir;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private final Map<String, VideoInfo> cache = new LinkedHashMap<>();

    public VideoRepository(Path dbFile, Path videoRootDir) throws IOException {
        this.dbFile = dbFile;
        this.videoRootDir = videoRootDir;
        Files.createDirectories(dbFile.getParent());
        Files.createDirectories(videoRootDir);
        load();
    }

    private void load() throws IOException {
        lock.writeLock().lock();
        try {
            cache.clear();
            if (!Files.exists(dbFile)) {
                saveInternal();
                return;
            }
            String json = Files.readString(dbFile, StandardCharsets.UTF_8);
            for (VideoInfo v : JsonUtil.parseVideoList(json)) {
                cache.put(v.getId(), v);
            }
        } catch (Exception e) {
            System.err.println("[VideoRepository] Cảnh báo đọc videos.json lỗi, khởi tạo mới: " + e.getMessage());
            cache.clear();
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void saveInternal() throws IOException {
        List<VideoInfo> list = new ArrayList<>(cache.values());
        String json = JsonUtil.toVideoListJson(list);
        Path tmp = dbFile.resolveSibling(dbFile.getFileName().toString() + ".tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, dbFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
            Files.move(tmp, dbFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public List<VideoInfo> findAll() {
        lock.readLock().lock();
        try {
            List<VideoInfo> out = new ArrayList<>(cache.values());
            out.sort(Comparator.comparing(VideoInfo::getCreatedAt).reversed());
            return out;
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<VideoInfo> findById(String id) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(cache.get(id));
        } finally {
            lock.readLock().unlock();
        }
    }

    public void upsert(VideoInfo video) {
        lock.writeLock().lock();
        try {
            cache.put(video.getId(), video);
            saveInternal();
        } catch (IOException e) {
            System.err.println("[VideoRepository] Lỗi ghi DB: " + e.getMessage());
        } finally {
            lock.writeLock().unlock();
        }
    }

    public void incrementViews(String id) {
        lock.writeLock().lock();
        try {
            VideoInfo v = cache.get(id);
            if (v != null) {
                v.setViews(v.getViews() + 1);
                saveInternal();
            }
        } catch (IOException e) {
            System.err.println("[VideoRepository] Lỗi cập nhật lượt xem: " + e.getMessage());
        } finally {
            lock.writeLock().unlock();
        }
    }

    public boolean delete(String id) {
        lock.writeLock().lock();
        try {
            VideoInfo removed = cache.remove(id);
            if (removed == null) return false;
            saveInternal();
        } catch (IOException e) {
            System.err.println("[VideoRepository] Lỗi xóa metadata: " + e.getMessage());
            return false;
        } finally {
            lock.writeLock().unlock();
        }
        // Xóa thư mục HLS tương ứng trên đĩa
        Path dir = videoRootDir.resolve(id).normalize();
        if (dir.startsWith(videoRootDir) && Files.exists(dir)) {
            deleteRecursively(dir);
        }
        return true;
    }

    public int countAll() {
        lock.readLock().lock();
        try {
            return cache.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    public int countReady() {
        lock.readLock().lock();
        try {
            int count = 0;
            for (VideoInfo v : cache.values()) {
                if (VideoInfo.STATUS_READY.equals(v.getStatus())) count++;
            }
            return count;
        } finally {
            lock.readLock().unlock();
        }
    }

    public static long computeDirectorySize(Path dir) {
        if (!Files.exists(dir)) return 0L;
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile)
                    .mapToLong(p -> {
                        try { return Files.size(p); } catch (IOException e) { return 0L; }
                    }).sum();
        } catch (IOException e) {
            return 0L;
        }
    }

    public static void deleteRecursively(Path target) {
        try (Stream<Path> walk = Files.walk(target)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}

package vn.edu.vku.hls.service;

import vn.edu.vku.hls.data.VideoRepository;
import vn.edu.vku.hls.model.VideoInfo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dịch vụ chuyển đổi audio/video sang HLS, gồm ABR video theo độ phân giải nguồn
 * và một luồng AAC cho các nguồn chỉ có âm thanh.
 */
public class TranscodingService {
    private static final DateTimeFormatter CREATED_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int[] STANDARD_HEIGHTS = {480, 720, 1080, 1440, 2160};

    private record QualityProfile(int height, int bitrateKbps) {
        String label() {
            return height + "p";
        }
    }

    private final Path videoRootDir;
    private final VideoRepository repository;
    private final ServerMonitorService monitor;
    private final MulticastDiscoveryService multicast;
    private final boolean ffmpegAvailable;
    private final boolean ffprobeAvailable;
    private final ExecutorService workerPool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ffmpeg-transcoder");
        t.setDaemon(true);
        return t;
    });

    public TranscodingService(Path videoRootDir,
                              VideoRepository repository,
                              ServerMonitorService monitor,
                              MulticastDiscoveryService multicast) {
        this.videoRootDir = videoRootDir;
        this.repository = repository;
        this.monitor = monitor;
        this.multicast = multicast;
        this.ffmpegAvailable = checkCommand("ffmpeg", "-version");
        this.ffprobeAvailable = checkCommand("ffprobe", "-version");
    }

    public boolean isFfmpegAvailable() {
        return ffmpegAvailable;
    }

    private boolean checkCommand(String cmd, String arg) {
        try {
            Process p = new ProcessBuilder(cmd, arg)
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                while (br.readLine() != null) { /* drain */ }
            }
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    public VideoInfo submitConversion(Path sourceFile, String title, boolean deleteSourceAfter) throws IOException {
        if (!Files.exists(sourceFile)) {
            throw new IOException("Không tìm thấy file nguồn: " + sourceFile);
        }
        String id = "vid_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String cleanTitle = (title == null || title.isBlank()) ? sourceFile.getFileName().toString() : title.trim();
        String now = LocalDateTime.now().format(CREATED_FMT);

        VideoInfo info = new VideoInfo(id, cleanTitle, sourceFile.getFileName().toString(), VideoInfo.STATUS_PROCESSING, now);
        info.setSourceSizeBytes(Files.size(sourceFile));
        repository.upsert(info);

        monitor.recordEvent("UPLOAD", "Tiếp nhận video \"" + cleanTitle + "\" (id=" + id + "), đưa vào hàng đợi FFmpeg ABR.");
        multicast.broadcastEvent("VIDEO_PROCESSING", id + "|" + cleanTitle);

        workerPool.submit(() -> runFfmpegJob(info, sourceFile, deleteSourceAfter));
        return info;
    }

    private void runFfmpegJob(VideoInfo info, Path sourceFile, boolean deleteSourceAfter) {
        Path outDir = videoRootDir.resolve(info.getId());
        try {
            if (!ffmpegAvailable) {
                throw new IOException("Chưa cài đặt FFmpeg hoặc chưa thêm FFmpeg vào biến môi trường PATH.");
            }
            if (!ffprobeAvailable) {
                throw new IOException("Chưa cài đặt FFprobe hoặc chưa thêm FFprobe vào biến môi trường PATH.");
            }
            Files.createDirectories(outDir);

            int sourceHeight = probeVideoHeight(sourceFile);
            boolean hasAudio = probeHasAudio(sourceFile);
            if (sourceHeight == 0 && !hasAudio) {
                throw new IOException("File không chứa luồng video hoặc âm thanh FFmpeg có thể phát.");
            }
            double duration = probeDuration(sourceFile);
            info.setDurationSec(duration);

            boolean audioOnly = sourceHeight == 0;
            if (!audioOnly) {
                try {
                    createThumbnail(sourceFile, outDir.resolve("thumbnail.jpg"));
                } catch (IOException e) {
                    monitor.recordEvent("THUMBNAIL", "Không tạo được ảnh xem trước cho " + info.getId() + ": " + e.getMessage());
                }
            }
            List<QualityProfile> profiles = audioOnly ? List.of() : buildQualityLadder(sourceHeight);
            info.setMediaType(audioOnly ? "AUDIO" : "VIDEO");
            List<String> cmd = audioOnly
                    ? buildAudioHlsCommand(sourceFile, outDir)
                    : buildAbrCommand(sourceFile, outDir, hasAudio, profiles);
            String qualitySummary = audioOnly ? "audio-only AAC" :
                    "ABR " + String.join(" + ", profiles.stream().map(QualityProfile::label).toList());
            monitor.recordEvent("TRANSCODE", "Đang convert " + info.getId() + " (" + qualitySummary + ")...");

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            StringBuilder tailLog = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (tailLog.length() > 2000) {
                        tailLog.delete(0, tailLog.length() - 1000);
                    }
                    tailLog.append(line).append('\n');
                }
            }

            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IOException("FFmpeg thất bại (exit=" + exitCode + "): " + lastLine(tailLog.toString()));
            }

            Path masterPlaylist = outDir.resolve("master.m3u8");
            if (!Files.exists(masterPlaylist)) {
                throw new IOException("FFmpeg hoàn tất nhưng không tạo được master.m3u8.");
            }

            // Bổ sung thông tin độ phân giải và dung lượng HLS
            info.setQualities(audioOnly ? List.of("Audio") : profiles.stream().map(QualityProfile::label).toList());
            long hlsSizeBytes = VideoRepository.computeDirectorySize(outDir);
            Path thumbnail = outDir.resolve("thumbnail.jpg");
            if (Files.exists(thumbnail)) hlsSizeBytes -= Files.size(thumbnail);
            info.setHlsSizeBytes(hlsSizeBytes);
            info.setStatus(VideoInfo.STATUS_READY);
            info.setErrorMessage("");
            repository.upsert(info);

            monitor.recordEvent("TRANSCODE", String.format(Locale.ROOT,
                    "Hoàn tất ABR HLS cho \"%s\" (%s) - %.1f MB tổng phân đoạn.",
                    info.getTitle(), info.getId(), info.getHlsSizeBytes() / (1024.0 * 1024.0)));
            multicast.broadcastEvent("VIDEO_READY", info.getId() + "|" + info.getTitle());

        } catch (Exception e) {
            info.setStatus(VideoInfo.STATUS_FAILED);
            info.setErrorMessage(e.getMessage());
            repository.upsert(info);
            monitor.recordEvent("TRANSCODE", "Lỗi chuyển đổi " + info.getId() + ": " + e.getMessage());
            multicast.broadcastEvent("VIDEO_FAILED", info.getId() + "|" + e.getMessage());
        } finally {
            if (deleteSourceAfter) {
                try { Files.deleteIfExists(sourceFile); } catch (IOException ignored) {}
            }
        }
    }

    private void createThumbnail(Path input, Path output) throws IOException, InterruptedException {
        List<String> cmd = List.of(
                "ffmpeg", "-y", "-i", input.toAbsolutePath().toString(),
                "-map", "0:V:0", "-frames:v", "1",
                "-vf", "scale=w='min(640,iw)':h=-2", "-q:v", "4",
                output.toAbsolutePath().toString()
        );
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        StringBuilder outputLog = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (outputLog.length() > 2000) outputLog.delete(0, outputLog.length() - 1000);
                outputLog.append(line).append('\n');
            }
        }
        int exitCode = process.waitFor();
        if (exitCode != 0 || !Files.exists(output) || Files.size(output) == 0) {
            Files.deleteIfExists(output);
            String details = outputLog.toString().isBlank() ? "không có thông tin lỗi" : lastLine(outputLog.toString());
            throw new IOException("FFmpeg không tạo được thumbnail: " + details);
        }
    }

    private List<QualityProfile> buildQualityLadder(int sourceHeight) {
        List<QualityProfile> profiles = new ArrayList<>();
        for (int height : STANDARD_HEIGHTS) {
            if (height <= sourceHeight) {
                profiles.add(new QualityProfile(height, bitrateForHeight(height)));
            }
        }
        if (profiles.isEmpty()) {
            profiles.add(new QualityProfile(sourceHeight, bitrateForHeight(sourceHeight)));
        }
        return profiles;
    }

    private int bitrateForHeight(int height) {
        if (height >= 2160) return 16_000;
        if (height >= 1440) return 9_000;
        if (height >= 1080) return 5_000;
        if (height >= 720) return 2_200;
        return 800;
    }

    private List<String> buildAbrCommand(Path input, Path outDir, boolean hasAudio,
                                         List<QualityProfile> profiles) {
        List<String> cmd = new ArrayList<>();
        cmd.add("ffmpeg");
        cmd.add("-y");
        cmd.add("-i");
        cmd.add(input.toAbsolutePath().toString());
        cmd.add("-filter_complex");
        cmd.add(buildScaleFilter(profiles));

        List<String> streamMap = new ArrayList<>();
        for (int i = 0; i < profiles.size(); i++) {
            QualityProfile profile = profiles.get(i);
            int maxRateKbps = (int) Math.ceil(profile.bitrateKbps() * 1.15);
            cmd.add("-map");
            cmd.add("[vout" + i + "]");
            if (hasAudio) {
                cmd.add("-map");
                cmd.add("0:a:0");
            }
            cmd.add("-c:v:" + i);
            cmd.add("libx264");
            cmd.add("-preset");
            cmd.add("veryfast");
            cmd.add("-pix_fmt");
            cmd.add("yuv420p");
            cmd.add("-b:v:" + i);
            cmd.add(profile.bitrateKbps() + "k");
            cmd.add("-maxrate:v:" + i);
            cmd.add(maxRateKbps + "k");
            cmd.add("-bufsize:v:" + i);
            cmd.add((profile.bitrateKbps() * 2) + "k");
            if (hasAudio) {
                cmd.add("-c:a:" + i);
                cmd.add("aac");
                cmd.add("-b:a:" + i);
                cmd.add(i == 0 ? "96k" : "128k");
            }
            streamMap.add("v:" + i + (hasAudio ? ",a:" + i : "") + ",name:" + profile.label());
        }
        if (hasAudio) {
            cmd.add("-ac");
            cmd.add("2");
        }

        // Căn chỉnh keyframe mỗi 4 giây giúp chuyển đổi chất lượng ABR mượt mà
        cmd.add("-force_key_frames");
        cmd.add("expr:gte(t,n_forced*4)");
        cmd.add("-sc_threshold");
        cmd.add("0");
        cmd.add("-f");
        cmd.add("hls");
        cmd.add("-hls_time");
        cmd.add("4");
        cmd.add("-hls_playlist_type");
        cmd.add("vod");
        cmd.add("-hls_flags");
        cmd.add("independent_segments");
        cmd.add("-hls_segment_filename");
        cmd.add(outDir.toAbsolutePath().resolve("stream_%v_seg_%03d.ts").toString());
        cmd.add("-master_pl_name");
        cmd.add("master.m3u8");
        cmd.add("-var_stream_map");
        cmd.add(String.join(" ", streamMap));
        cmd.add(outDir.toAbsolutePath().resolve("stream_%v.m3u8").toString());
        return cmd;
    }

    private List<String> buildAudioHlsCommand(Path input, Path outDir) {
        List<String> cmd = new ArrayList<>();
        cmd.add("ffmpeg");
        cmd.add("-y");
        cmd.add("-i");
        cmd.add(input.toAbsolutePath().toString());
        cmd.add("-map");
        cmd.add("0:a:0");
        cmd.add("-vn");
        cmd.add("-c:a:0");
        cmd.add("aac");
        cmd.add("-b:a:0");
        cmd.add("192k");
        cmd.add("-ac");
        cmd.add("2");
        cmd.add("-f");
        cmd.add("hls");
        cmd.add("-hls_time");
        cmd.add("6");
        cmd.add("-hls_playlist_type");
        cmd.add("vod");
        cmd.add("-hls_flags");
        cmd.add("independent_segments");
        cmd.add("-hls_segment_filename");
        cmd.add(outDir.toAbsolutePath().resolve("stream_%v_seg_%03d.ts").toString());
        cmd.add("-master_pl_name");
        cmd.add("master.m3u8");
        cmd.add("-var_stream_map");
        cmd.add("a:0,name:audio");
        cmd.add(outDir.toAbsolutePath().resolve("stream_%v.m3u8").toString());
        return cmd;
    }

    private String buildScaleFilter(List<QualityProfile> profiles) {
        StringBuilder filter = new StringBuilder();
        if (profiles.size() > 1) {
            filter.append("[0:v]split=").append(profiles.size());
            for (int i = 0; i < profiles.size(); i++) {
                filter.append("[v").append(i).append("]");
            }
            filter.append(";");
        }
        for (int i = 0; i < profiles.size(); i++) {
            if (i > 0) filter.append(";");
            String inputLabel = profiles.size() > 1 ? "[v" + i + "]" : "[0:v]";
            filter.append(inputLabel)
                    .append("scale=-2:")
                    .append(profiles.get(i).height())
                    .append("[vout")
                    .append(i)
                    .append("]");
        }
        return filter.toString();
    }

    private int probeVideoHeight(Path input) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(
                "ffprobe", "-v", "error",
                // V excludes attached cover art so audio-only files are not treated as videos.
                "-select_streams", "V:0",
                "-show_entries", "stream=height",
                "-of", "csv=p=0",
                input.toAbsolutePath().toString()
        ).redirectErrorStream(true).start();
        String output;
        try (InputStreamReader reader = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8);
             BufferedReader br = new BufferedReader(reader)) {
            output = br.readLine();
        }
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new IOException("Không đọc được luồng video bằng FFprobe.");
        }
        if (output == null || output.isBlank()) {
            return 0;
        }
        try {
            int height = Integer.parseInt(output.trim());
            if (height < 1) throw new NumberFormatException("height must be positive");
            return height;
        } catch (NumberFormatException e) {
            throw new IOException("FFprobe trả về độ phân giải video không hợp lệ: " + output, e);
        }
    }

    private boolean probeHasAudio(Path input) {
        try {
            Process p = new ProcessBuilder(
                    "ffprobe", "-v", "error",
                    "-select_streams", "a",
                    "-show_entries", "stream=index",
                    "-of", "csv=p=0",
                    input.toAbsolutePath().toString()
            ).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) out.append(line.trim());
            }
            p.waitFor();
            return !out.toString().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private double probeDuration(Path input) {
        try {
            Process p = new ProcessBuilder(
                    "ffprobe", "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    input.toAbsolutePath().toString()
            ).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) out.append(line.trim());
            }
            p.waitFor();
            return Double.parseDouble(out.toString());
        } catch (Exception e) {
            return 0.0;
        }
    }

    private String lastLine(String text) {
        String[] lines = text.strip().split("\\R");
        return lines.length == 0 ? "unknown error" : lines[lines.length - 1];
    }

    public void shutdown() {
        workerPool.shutdownNow();
    }
}

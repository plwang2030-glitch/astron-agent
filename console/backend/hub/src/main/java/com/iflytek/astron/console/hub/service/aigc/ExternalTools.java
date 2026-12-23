package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Runs the command-line tools the detectors rely on: ffprobe / ffmpeg (media facts, frame grabs,
 * clips for size-limited cloud APIs) and c2patool (official C2PA manifest reader). Arguments are
 * passed as a list, never through a shell.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExternalTools {

    private static final int MAX_OUTPUT_BYTES = 4 * 1024 * 1024;

    private final AigcProperties props;
    private final Map<String, Boolean> availability = new ConcurrentHashMap<>();

    public record Result(int exitCode, String stdout, String stderr, boolean timedOut) {
        public boolean ok() {
            return !timedOut && exitCode == 0;
        }
    }

    public boolean hasFfmpeg() {
        return available(props.getFfmpegPath(), "-version");
    }

    public boolean hasFfprobe() {
        return available(props.getFfprobePath(), "-version");
    }

    public boolean hasC2patool() {
        return available(props.getC2patoolPath(), "--version");
    }

    /** Version string of c2patool, e.g. {@code c2patool 0.29.0}. */
    public String c2patoolVersion() {
        if (!hasC2patool()) {
            return null;
        }
        Result r = run(List.of(props.getC2patoolPath(), "--version"), 10);
        return StringUtils.trimToNull(r.stdout());
    }

    private boolean available(String binary, String versionFlag) {
        if (StringUtils.isBlank(binary)) {
            return false;
        }
        return availability.computeIfAbsent(binary, b -> {
            Result r = run(List.of(b, versionFlag), 10);
            boolean ok = r.ok();
            log.info("AIGC external tool check, binary={}, available={}", b, ok);
            return ok;
        });
    }

    public Result run(List<String> command, int timeoutSeconds) {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(false).start();
        } catch (IOException e) {
            return new Result(-1, "", e.getMessage(), false);
        }
        try {
            process.getOutputStream().close();
            StreamCollector out = new StreamCollector(process.getInputStream());
            StreamCollector err = new StreamCollector(process.getErrorStream());
            out.start();
            err.start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new Result(-1, out.text(), err.text(), true);
            }
            out.join(2000);
            err.join(2000);
            return new Result(process.exitValue(), out.text(), err.text(), false);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return new Result(-1, "", "interrupted", true);
        } catch (IOException e) {
            process.destroyForcibly();
            return new Result(-1, "", e.getMessage(), false);
        }
    }

    /** Media facts from ffprobe; empty object when ffprobe is missing or fails. */
    public JSONObject probe(Path file) {
        JSONObject info = new JSONObject();
        if (!hasFfprobe()) {
            return info;
        }
        Result r = run(List.of(props.getFfprobePath(), "-v", "error", "-print_format", "json", "-show_format",
                "-show_streams", file.toString()), 30);
        if (!r.ok() || StringUtils.isBlank(r.stdout())) {
            return info;
        }
        try {
            JSONObject json = JSON.parseObject(r.stdout());
            JSONObject format = json.getJSONObject("format");
            if (format != null) {
                info.put("formatName", format.getString("format_name"));
                info.put("durationSec", format.getDouble("duration"));
                info.put("bitRate", format.getLong("bit_rate"));
                if (format.getJSONObject("tags") != null) {
                    info.put("tags", format.getJSONObject("tags"));
                }
            }
            JSONArray streams = json.getJSONArray("streams");
            JSONArray streamTags = new JSONArray();
            if (streams != null) {
                for (int i = 0; i < streams.size(); i++) {
                    JSONObject s = streams.getJSONObject(i);
                    if ("video".equals(s.getString("codec_type")) && !info.containsKey("codec")) {
                        info.put("codec", s.getString("codec_name"));
                        info.put("width", s.getInteger("width"));
                        info.put("height", s.getInteger("height"));
                        info.put("frameRate", s.getString("avg_frame_rate"));
                        info.put("frames", s.getString("nb_frames"));
                    }
                    if ("audio".equals(s.getString("codec_type"))) {
                        info.put("hasAudio", true);
                    }
                    if (s.getJSONObject("tags") != null) {
                        streamTags.add(s.getJSONObject("tags"));
                    }
                }
            }
            if (!streamTags.isEmpty()) {
                info.put("streamTags", streamTags);
            }
        } catch (Exception e) {
            log.warn("ffprobe output not parsed, errorType={}", e.getClass().getSimpleName());
        }
        return info;
    }

    /**
     * Re-encodes a video into a small H.264 MP4 clip (first {@code seconds}, at most {@code maxHeight}
     * lines, no audio) for APIs with size and duration limits.
     */
    public byte[] clipVideo(Path input, int seconds, int maxHeight, int crf) throws IOException {
        Path out = Files.createTempFile("aigc-clip-", ".mp4");
        try {
            List<String> cmd = new ArrayList<>(List.of(props.getFfmpegPath(), "-v", "error", "-y", "-i",
                    input.toString(), "-t", String.valueOf(seconds), "-vf",
                    "scale=-2:'min(" + maxHeight + ",ih)'", "-c:v", "libx264", "-preset", "veryfast", "-crf",
                    String.valueOf(crf), "-pix_fmt", "yuv420p", "-an", "-movflags", "+faststart", out.toString()));
            Result r = run(cmd, 120);
            if (!r.ok()) {
                throw new IOException("ffmpeg clip failed: " + StringUtils.abbreviate(r.stderr(), 300));
            }
            return Files.readAllBytes(out);
        } finally {
            Files.deleteIfExists(out);
        }
    }

    /**
     * Converts an image (webp, heic, bmp, gif ...) to JPEG, at most {@code maxSide} pixels wide or
     * high.
     */
    public byte[] toJpeg(Path input, int maxSide) throws IOException {
        Path out = Files.createTempFile("aigc-img-", ".jpg");
        try {
            Result r = run(List.of(props.getFfmpegPath(), "-v", "error", "-y", "-i", input.toString(), "-frames:v",
                    "1", "-vf", "scale='min(" + maxSide + ",iw)':-2", "-q:v", "3", out.toString()), 60);
            if (!r.ok()) {
                throw new IOException("ffmpeg convert failed: " + StringUtils.abbreviate(r.stderr(), 300));
            }
            return Files.readAllBytes(out);
        } finally {
            Files.deleteIfExists(out);
        }
    }

    /** A JPEG frame from {@code atSecond} of a video, for the report thumbnail. */
    public byte[] frame(Path video, double atSecond, int maxSide) throws IOException {
        Path out = Files.createTempFile("aigc-frame-", ".jpg");
        try {
            Result r = run(List.of(props.getFfmpegPath(), "-v", "error", "-y", "-ss", String.valueOf(atSecond), "-i",
                    video.toString(), "-frames:v", "1", "-vf", "scale='min(" + maxSide + ",iw)':-2", "-q:v", "4",
                    out.toString()), 60);
            if (!r.ok() || Files.size(out) == 0) {
                throw new IOException("ffmpeg frame failed: " + StringUtils.abbreviate(r.stderr(), 300));
            }
            return Files.readAllBytes(out);
        } finally {
            Files.deleteIfExists(out);
        }
    }

    /** Writes the media to a temp file with its real extension; the caller deletes it. */
    public static Path tempFile(MediaFile media) throws IOException {
        Path p = Files.createTempFile("aigc-", "." + StringUtils.defaultIfBlank(media.ext(), "bin"));
        Files.write(p, media.bytes());
        return p;
    }

    private static final class StreamCollector extends Thread {
        private final InputStream in;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        StreamCollector(InputStream in) {
            this.in = in;
            setDaemon(true);
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            try {
                int n;
                while ((n = in.read(chunk)) != -1) {
                    if (buffer.size() < MAX_OUTPUT_BYTES) {
                        buffer.write(chunk, 0, Math.min(n, MAX_OUTPUT_BYTES - buffer.size()));
                    }
                }
            } catch (IOException ignored) {
                // process ended
            }
        }

        String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}

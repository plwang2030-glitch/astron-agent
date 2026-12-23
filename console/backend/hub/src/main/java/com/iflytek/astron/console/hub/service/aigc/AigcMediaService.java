package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.toolkit.util.S3Util;
import com.iflytek.astron.console.toolkit.util.ssrf.SsrfValidators;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Loads the file under examination exactly once: from this platform's object storage (chat uploads)
 * or from a public http(s) URL with SSRF protection, then identifies its real type from the
 * content, hashes it and keeps an evidence copy keyed by SHA-256.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcMediaService {

    private static final int MAX_REDIRECTS = 3;

    private final AigcProperties props;
    private final S3Util s3Util;
    private final ExternalTools tools;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** Thrown for input problems the caller should fix (bad URL, unsupported type, too large). */
    public static class MediaException extends IllegalArgumentException {
        public MediaException(String message) {
            super(message);
        }
    }

    public MediaFile load(String url, String fileNameHint) {
        if (StringUtils.isBlank(url)) {
            throw new MediaException("缺少文件地址");
        }
        String trimmed = url.trim();
        String key = storageKey(trimmed);
        byte[] bytes = key != null ? readStorage(key) : download(trimmed);
        String name = StringUtils.defaultIfBlank(fileNameHint, fileNameOf(key != null ? key : trimmed));
        return fromBytes(bytes, name);
    }

    public MediaFile fromBytes(byte[] bytes, String fileName) {
        if (bytes == null || bytes.length == 0) {
            throw new MediaException("文件为空");
        }
        if (bytes.length > props.getMaxFileBytes()) {
            throw new MediaException("文件超过 " + props.getMaxFileBytes() / 1024 / 1024 + "MB 上限");
        }
        String[] type = sniff(bytes);
        if (type == null) {
            throw new MediaException("只支持图片（jpg / png / webp / gif / bmp / heic / tiff）和视频（mp4 / mov / avi / flv / mkv / webm）");
        }
        JSONObject info = new JSONObject();
        Path tmp = null;
        try {
            tmp = Files.createTempFile("aigc-probe-", "." + type[2]);
            Files.write(tmp, bytes);
            info = tools.probe(tmp);
        } catch (IOException e) {
            log.warn("AIGC probe skipped, errorType={}", e.getClass().getSimpleName());
        } finally {
            deleteQuietly(tmp);
        }
        String name = StringUtils.left(StringUtils.defaultIfBlank(fileName, "file." + type[2]), 200);
        return new MediaFile(name, type[0], type[1], type[2], bytes, sha256(bytes), info);
    }

    /** Stores the examined bytes once per hash; returns the object key. */
    public String preserve(MediaFile media) {
        String key = "aigc-evidence/" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "/" + media.sha256()
                + "." + media.ext();
        s3Util.putObject(key, media.bytes(), media.mime());
        return key;
    }

    public byte[] readEvidence(String key) {
        return readStorage(key);
    }

    public String urlOf(String key) {
        return s3Util.getS3Url(key);
    }

    // ------------------------------------------------------------------ sources

    /** Object key when the URL points into this platform's bucket, else {@code null}. */
    String storageKey(String url) {
        String prefix = s3Util.getS3Prefix();
        for (String candidate : new String[] {prefix, prefix.replaceFirst("^https://", "http://"),
                prefix.replaceFirst("^http://", "https://")}) {
            if (StringUtils.isNotBlank(candidate) && url.startsWith(candidate)) {
                String rest = StringUtils.substringBefore(url.substring(candidate.length()), "?");
                return URLDecoder.decode(rest, StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private byte[] readStorage(String key) {
        if (key.contains("..")) {
            throw new MediaException("文件地址不合法");
        }
        try (InputStream in = s3Util.getObject(key)) {
            if (in == null) {
                throw new MediaException("文件不存在或已过期：" + fileNameOf(key));
            }
            return readLimited(in);
        } catch (IOException e) {
            throw new MediaException("读取文件失败：" + e.getMessage());
        }
    }

    private byte[] download(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new MediaException("文件地址不合法");
        }
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkPublic(uri);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(props.getDownloadTimeoutSeconds()))
                    .header("User-Agent", "AstronAigcDetector/1.0")
                    .GET()
                    .build();
            try {
                HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    String location = response.headers().firstValue("Location").orElse(null);
                    response.body().close();
                    if (location == null) {
                        throw new MediaException("下载失败：重定向缺少地址");
                    }
                    uri = uri.resolve(location);
                    continue;
                }
                if (status != 200) {
                    response.body().close();
                    throw new MediaException("下载失败：HTTP " + status);
                }
                long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                if (declared > props.getMaxFileBytes()) {
                    response.body().close();
                    throw new MediaException("文件超过 " + props.getMaxFileBytes() / 1024 / 1024 + "MB 上限");
                }
                try (InputStream in = response.body()) {
                    return readLimited(in);
                }
            } catch (IOException e) {
                throw new MediaException("下载失败：" + e.getClass().getSimpleName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MediaException("下载被中断");
            }
        }
        throw new MediaException("下载失败：重定向次数过多");
    }

    /** Only public http(s) hosts: blocks loopback, private, link-local and metadata addresses. */
    private void checkPublic(URI uri) {
        String scheme = StringUtils.lowerCase(uri.getScheme(), Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new MediaException("只支持 http / https 地址");
        }
        if (StringUtils.isBlank(uri.getHost())) {
            throw new MediaException("文件地址不合法");
        }
        if (props.isAllowPrivateUrls()) {
            return;
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                if (SsrfValidators.isRestrictedAddress(address)) {
                    throw new MediaException("不允许访问内网地址");
                }
            }
        } catch (java.net.UnknownHostException e) {
            throw new MediaException("无法解析域名：" + uri.getHost());
        }
    }

    private byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[64 * 1024];
        long limit = props.getMaxFileBytes();
        int n;
        while ((n = in.read(chunk)) != -1) {
            out.write(chunk, 0, n);
            if (out.size() > limit) {
                throw new MediaException("文件超过 " + limit / 1024 / 1024 + "MB 上限");
            }
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ type detection

    /** {mediaType, mime, ext} from magic bytes, or {@code null} for unsupported content. */
    static String[] sniff(byte[] b) {
        if (b.length < 12) {
            return null;
        }
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return new String[] {Aigc.IMAGE, "image/jpeg", "jpg"};
        }
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return new String[] {Aigc.IMAGE, "image/png", "png"};
        }
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
            return new String[] {Aigc.IMAGE, "image/gif", "gif"};
        }
        if (b[0] == 'B' && b[1] == 'M') {
            return new String[] {Aigc.IMAGE, "image/bmp", "bmp"};
        }
        if ((b[0] == 'I' && b[1] == 'I' && b[2] == 42 && b[3] == 0) || (b[0] == 'M' && b[1] == 'M' && b[2] == 0 && b[3] == 42)) {
            return new String[] {Aigc.IMAGE, "image/tiff", "tif"};
        }
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F') {
            String form = new String(b, 8, 4, StandardCharsets.US_ASCII);
            if ("WEBP".equals(form)) {
                return new String[] {Aigc.IMAGE, "image/webp", "webp"};
            }
            if ("AVI ".equals(form)) {
                return new String[] {Aigc.VIDEO, "video/x-msvideo", "avi"};
            }
            return null;
        }
        if (b[0] == 'F' && b[1] == 'L' && b[2] == 'V') {
            return new String[] {Aigc.VIDEO, "video/x-flv", "flv"};
        }
        if ((b[0] & 0xFF) == 0x1A && (b[1] & 0xFF) == 0x45 && (b[2] & 0xFF) == 0xDF && (b[3] & 0xFF) == 0xA3) {
            String head = new String(b, 0, Math.min(b.length, 64), StandardCharsets.ISO_8859_1);
            return head.contains("webm") ? new String[] {Aigc.VIDEO, "video/webm", "webm"}
                    : new String[] {Aigc.VIDEO, "video/x-matroska", "mkv"};
        }
        if (b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            String brand = new String(b, 8, 4, StandardCharsets.US_ASCII);
            if (brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1") || brand.startsWith("heim")) {
                return new String[] {Aigc.IMAGE, "image/heic", "heic"};
            }
            if (brand.startsWith("avif")) {
                return new String[] {Aigc.IMAGE, "image/avif", "avif"};
            }
            if (brand.startsWith("qt")) {
                return new String[] {Aigc.VIDEO, "video/quicktime", "mov"};
            }
            return new String[] {Aigc.VIDEO, "video/mp4", "mp4"};
        }
        return null;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String fileNameOf(String path) {
        String clean = StringUtils.substringBefore(path, "?");
        String name = StringUtils.substringAfterLast(clean, "/");
        return URLDecoder.decode(StringUtils.defaultIfBlank(name, clean), StandardCharsets.UTF_8);
    }

    private static void deleteQuietly(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
                // temp file
            }
        }
    }
}

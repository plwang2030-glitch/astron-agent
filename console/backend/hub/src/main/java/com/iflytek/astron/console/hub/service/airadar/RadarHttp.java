package com.iflytek.astron.console.hub.service.airadar;

import com.iflytek.astron.console.toolkit.util.ssrf.SsrfValidators;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP for the radar: redirects are followed by hand so every hop is checked, bodies are size
 * limited, and the charset comes from the header or the document. URLs given by users (custom
 * feeds, {@code read}) must resolve to public addresses.
 */
@Component
@RequiredArgsConstructor
public class RadarHttp {

    public static final String BROWSER_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/130.0 Safari/537.36 AstronRadar/1.0";
    private static final int MAX_REDIRECTS = 4;
    private static final Pattern META_CHARSET = Pattern.compile("charset=[\"']?([A-Za-z0-9_\\-]+)", Pattern.CASE_INSENSITIVE);

    private final AiRadarProperties props;

    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public record Page(String url, int status, String contentType, byte[] body) {
        public String text() {
            return decode(body, contentType);
        }

        public boolean isPdf() {
            return StringUtils.containsIgnoreCase(contentType, "pdf")
                    || (body.length > 4 && body[0] == '%' && body[1] == 'P' && body[2] == 'D' && body[3] == 'F');
        }
    }

    public static class FetchException extends IllegalStateException {
        public FetchException(String message) {
            super(message);
        }
    }

    public Page get(String url, Map<String, String> headers, boolean userSupplied) {
        return send("GET", url, headers, null, userSupplied);
    }

    public Page postForm(String url, Map<String, String> headers) {
        return send("POST", url, headers, "", false);
    }

    private Page send(String method, String url, Map<String, String> headers, String body, boolean userSupplied) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("地址不合法：" + StringUtils.abbreviate(url, 120));
        }
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkUri(uri, userSupplied);
            HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(props.getFetchTimeoutSeconds()))
                    // SEC EDGAR rejects browser agents: it requires one naming the caller and a contact.
                    .setHeader("User-Agent", isSec(uri) ? props.getSecUserAgent() : BROWSER_UA)
                    .setHeader("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            if (headers != null) {
                // setHeader, not header: a caller's value replaces the default instead of adding a second one.
                headers.forEach(b::setHeader);
            }
            if ("POST".equals(method)) {
                b.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofString(StringUtils.defaultString(body)));
            } else {
                b.GET();
            }
            try {
                HttpResponse<InputStream> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
                int status = resp.statusCode();
                if (status >= 300 && status < 400) {
                    String location = resp.headers().firstValue("Location").orElse(null);
                    resp.body().close();
                    if (location == null) {
                        throw new FetchException("重定向缺少地址");
                    }
                    uri = uri.resolve(location);
                    method = "GET";
                    continue;
                }
                byte[] data;
                try (InputStream in = resp.body()) {
                    data = readLimited(in);
                }
                data = gunzipIfNeeded(data);
                if (status != 200) {
                    throw new FetchException("HTTP " + status);
                }
                return new Page(uri.toString(), status, resp.headers().firstValue("Content-Type").orElse(""), data);
            } catch (IOException e) {
                throw new FetchException(e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FetchException("请求被中断");
            }
        }
        throw new FetchException("重定向次数过多");
    }

    static boolean isSec(URI uri) {
        String host = StringUtils.lowerCase(StringUtils.defaultString(uri.getHost()), Locale.ROOT);
        return host.equals("sec.gov") || host.endsWith(".sec.gov");
    }

    private void checkUri(URI uri, boolean userSupplied) {
        String scheme = StringUtils.lowerCase(uri.getScheme(), Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme) || StringUtils.isBlank(uri.getHost())) {
            throw new IllegalArgumentException("只支持 http / https 地址");
        }
        if (!userSupplied || props.isAllowPrivateUrls()) {
            return;
        }
        try {
            for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                if (SsrfValidators.isRestrictedAddress(a)) {
                    throw new IllegalArgumentException("不允许访问内网地址");
                }
            }
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("无法解析域名：" + uri.getHost());
        }
    }

    /**
     * Some publishers compress even without {@code Accept-Encoding} (deepmind.google does so now and
     * then). Java's HttpClient does not decompress, so an XML parse would fail on the raw bytes.
     */
    static byte[] gunzipIfNeeded(byte[] data) {
        if (data.length < 2 || (data[0] & 0xFF) != 0x1F || (data[1] & 0xFF) != 0x8B) {
            return data;
        }
        try (java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
            return gz.readAllBytes();
        } catch (IOException e) {
            return data;
        }
    }

    private byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[64 * 1024];
        int n;
        while ((n = in.read(chunk)) != -1) {
            out.write(chunk, 0, n);
            if (out.size() > props.getMaxPageBytes()) {
                throw new FetchException("页面超过 " + props.getMaxPageBytes() / 1024 / 1024 + "MB");
            }
        }
        return out.toByteArray();
    }

    static String decode(byte[] body, String contentType) {
        Charset cs = null;
        Matcher m = META_CHARSET.matcher(StringUtils.defaultString(contentType));
        if (m.find()) {
            cs = charset(m.group(1));
        }
        if (cs == null) {
            String head = new String(body, 0, Math.min(body.length, 2048), StandardCharsets.ISO_8859_1);
            Matcher hm = META_CHARSET.matcher(head);
            Matcher xml = Pattern.compile("encoding=[\"']([A-Za-z0-9_\\-]+)[\"']").matcher(head);
            if (xml.find()) {
                cs = charset(xml.group(1));
            } else if (hm.find()) {
                cs = charset(hm.group(1));
            }
        }
        return new String(body, cs == null ? StandardCharsets.UTF_8 : cs);
    }

    private static Charset charset(String name) {
        try {
            return Charset.forName(name);
        } catch (Exception e) {
            return null;
        }
    }
}

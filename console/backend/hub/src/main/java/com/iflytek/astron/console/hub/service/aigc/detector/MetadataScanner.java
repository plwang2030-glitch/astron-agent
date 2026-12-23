package com.iflytek.astron.console.hub.service.aigc.detector;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.lang3.StringUtils;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Reads metadata containers (JPEG APPn / COM, PNG text chunks, WebP RIFF chunks, ISO-BMFF boxes)
 * without decoding pixels, and finds AIGC labels in them:
 * <ul>
 * <li>GB 45438-2025 implicit label: {@code {"Label":"1","ContentProducer":...}}, written e.g. as
 * XMP {@code TC260:AIGC} (namespace {@code http://www.tc260.org.cn/ns/AIGC/1.0/});</li>
 * <li>IPTC {@code DigitalSourceType} (trainedAlgorithmicMedia etc.);</li>
 * <li>generator traces (Stable Diffusion parameters, ComfyUI workflow, tool names);</li>
 * <li>presence of a C2PA manifest store (JUMBF).</li>
 * </ul>
 * Metadata is easily stripped by re-encoding, so finding nothing proves nothing.
 */
public final class MetadataScanner {

    private static final int MAX_SEGMENT = 2 * 1024 * 1024;
    private static final int RAW_WINDOW = 2 * 1024 * 1024;
    private static final byte[] C2PA_UUID = hex("d8fec3d61b0e483c92975828877ec481");

    private static final Pattern TC260_ELEMENT = Pattern.compile("TC260:AIGC>\\s*(\\{.*?\\})\\s*</", Pattern.DOTALL);
    private static final Pattern TC260_ATTR = Pattern.compile("TC260:AIGC\\s*=\\s*[\"'](\\{.*?\\})[\"']", Pattern.DOTALL);
    private static final Pattern LABEL_JSON = Pattern.compile("\\{[^{}]{0,2000}\"Label\"\\s*:\\s*\"?[0-9]\"?[^{}]{0,2000}\\}");
    private static final Pattern SOURCE_TYPE = Pattern.compile("digitalsourcetype/([A-Za-z]+)");

    /** IPTC digital source types meaning the content was produced by generative AI. */
    static final Set<String> AI_SOURCE_TYPES = Set.of("trainedAlgorithmicMedia", "compositeWithTrainedAlgorithmicMedia",
            "algorithmicMedia");
    /** Partly synthetic or AI-enhanced. */
    static final Set<String> PARTIAL_SOURCE_TYPES = Set.of("compositeSynthetic", "algorithmicallyEnhanced", "composite");

    /** Strong traces: written only by generation tools. */
    private static final Map<String, String> STRONG_TRACES = new LinkedHashMap<>();
    /** Tool names; a name in metadata suggests, but does not prove, generation. */
    private static final Map<String, String> TOOL_NAMES = new LinkedHashMap<>();

    static {
        STRONG_TRACES.put("Negative prompt:", "Stable Diffusion WebUI 生成参数");
        STRONG_TRACES.put("\"class_type\"", "ComfyUI 工作流");
        STRONG_TRACES.put("invokeai_metadata", "InvokeAI 生成参数");
        STRONG_TRACES.put("aigc_info", "AIGC 生成信息（aigc_info）");
        STRONG_TRACES.put("Made with Google AI", "Google AI 生成声明");

        String[][] tools = {
                {"Stable Diffusion", "Stable Diffusion"}, {"ComfyUI", "ComfyUI"}, {"NovelAI", "NovelAI"},
                {"Midjourney", "Midjourney"}, {"DALL-E", "OpenAI DALL·E"}, {"DALL·E", "OpenAI DALL·E"},
                {"ChatGPT", "OpenAI ChatGPT"}, {"GPT-4o", "OpenAI GPT-4o"}, {"Firefly", "Adobe Firefly"},
                {"Gemini", "Google Gemini"}, {"Imagen", "Google Imagen"}, {"Sora", "OpenAI Sora"},
                {"Runway", "Runway"}, {"Kling", "快手可灵"}, {"kling", "快手可灵"}, {"可灵", "快手可灵"},
                {"Dreamina", "字节即梦"}, {"dreamina", "字节即梦"}, {"即梦", "字节即梦"}, {"Jimeng", "字节即梦"},
                {"jimeng", "字节即梦"}, {"Doubao", "字节豆包"}, {"豆包", "字节豆包"}, {"Hailuo", "MiniMax 海螺"},
                {"hailuo", "MiniMax 海螺"}, {"海螺", "MiniMax 海螺"}, {"MiniMax", "MiniMax"}, {"Vidu", "生数 Vidu"},
                {"Tongyi", "阿里通义"}, {"通义", "阿里通义"}, {"Wanx", "阿里通义万相"}, {"万相", "阿里通义万相"},
                {"Hunyuan", "腾讯混元"}, {"混元", "腾讯混元"}, {"ERNIE", "百度文心"}, {"文心一格", "百度文心一格"},
                {"SenseNova", "商汤日日新"}, {"FLUX", "FLUX"}, {"Ideogram", "Ideogram"}, {"Leonardo", "Leonardo.Ai"},
                {"Grok", "xAI Grok"}, {"Pika", "Pika"}, {"Luma", "Luma"}};
        for (String[] t : tools) {
            TOOL_NAMES.put(t[0], t[1]);
        }
    }

    private MetadataScanner() {}

    /** What the scan found. */
    public record Scan(String container, int segments, JSONObject gb45438, String gbSource, List<String> sourceTypes,
            List<String> strongTraces, List<String> toolNames, boolean c2paPresent, List<String> samples) {}

    public static Scan scan(byte[] b, String ext, JSONObject probeInfo) {
        List<byte[]> segments = new ArrayList<>();
        boolean[] c2pa = {false};
        String container;
        boolean structured = true;
        if (isJpeg(b)) {
            container = "JPEG";
            jpeg(b, segments, c2pa);
        } else if (isPng(b)) {
            container = "PNG";
            png(b, segments, c2pa);
        } else if (isRiff(b, "WEBP")) {
            container = "WebP";
            riff(b, segments, c2pa);
        } else if (b.length > 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            container = "ISO-BMFF";
            bmff(b, 0, b.length, 0, segments, c2pa);
        } else {
            container = StringUtils.upperCase(StringUtils.defaultString(ext, "RAW"), Locale.ROOT);
            structured = false;
            segments.add(slice(b, 0, Math.min(b.length, RAW_WINDOW)));
            if (b.length > RAW_WINDOW) {
                segments.add(slice(b, Math.max(RAW_WINDOW, b.length - RAW_WINDOW), b.length));
            }
        }
        StringBuilder text = new StringBuilder();
        for (byte[] seg : segments) {
            text.append(decode(seg)).append('\n');
        }
        if (probeInfo != null) {
            if (probeInfo.get("tags") != null) {
                text.append(JSON.toJSONString(probeInfo.get("tags"))).append('\n');
            }
            if (probeInfo.get("streamTags") != null) {
                text.append(JSON.toJSONString(probeInfo.get("streamTags"))).append('\n');
            }
        }
        String all = unescapeXml(text.toString());
        if (!c2pa[0] && all.contains("c2pa") && all.contains("jumb")) {
            c2pa[0] = true;
        }

        JSONObject gb = null;
        String gbSource = null;
        for (Pattern p : new Pattern[] {TC260_ELEMENT, TC260_ATTR}) {
            Matcher m = p.matcher(all);
            if (m.find()) {
                gb = parseLabel(m.group(1));
                if (gb != null) {
                    gbSource = "XMP TC260:AIGC";
                    break;
                }
            }
        }
        if (gb == null) {
            Matcher m = LABEL_JSON.matcher(all);
            while (m.find()) {
                JSONObject candidate = parseLabel(m.group());
                if (candidate != null && (candidate.containsKey("ContentProducer") || candidate.containsKey("ProduceID"))) {
                    gb = candidate;
                    gbSource = "元数据 AIGC 字段";
                    break;
                }
            }
        }

        Set<String> sourceTypes = new LinkedHashSet<>();
        Matcher st = SOURCE_TYPE.matcher(all);
        while (st.find()) {
            sourceTypes.add(st.group(1));
        }
        Set<String> strong = new LinkedHashSet<>();
        for (var e : STRONG_TRACES.entrySet()) {
            if (all.contains(e.getKey())) {
                strong.add(e.getValue());
            }
        }
        if (all.contains("Steps:") && all.contains("Sampler:") && all.contains("Seed:")) {
            strong.add("Stable Diffusion WebUI 生成参数");
        }
        Set<String> names = new LinkedHashSet<>();
        for (var e : TOOL_NAMES.entrySet()) {
            // Unstructured files are scanned raw: only accept longer names there to avoid chance matches.
            if ((structured || e.getKey().length() >= 6) && containsWord(all, e.getKey())) {
                names.add(e.getValue());
            }
        }
        List<String> samples = new ArrayList<>();
        for (String marker : List.of("TC260", "DigitalSourceType", "CreatorTool", "Software", "parameters", "aigc_info")) {
            int i = all.indexOf(marker);
            if (i >= 0 && samples.size() < 4) {
                samples.add(StringUtils.abbreviate(all.substring(i, Math.min(all.length(), i + 240)).replaceAll("\\s+", " "), 240));
            }
        }
        return new Scan(container, segments.size(), gb, gbSource, new ArrayList<>(sourceTypes), new ArrayList<>(strong),
                new ArrayList<>(names), c2pa[0], samples);
    }

    /** Decodes the digits of a GB 45438 / TC260 ContentProducer code (best effort). */
    public static JSONObject decodeProducer(String code) {
        JSONObject out = new JSONObject();
        if (StringUtils.isBlank(code) || code.length() < 4) {
            return out;
        }
        out.put("formatVersion", code.substring(0, 2));
        char entity = code.charAt(2);
        out.put("entityType", entity == '1' ? "组织" : entity == '2' ? "个人" : String.valueOf(entity));
        if (code.length() >= 22 && code.charAt(3) == '1') {
            out.put("unifiedSocialCreditCode", code.substring(4, 22));
        }
        if (code.length() >= 23) {
            char kind = code.charAt(22);
            out.put("serviceKind", kind == '1' ? "生成合成服务" : kind == '2' ? "内容传播服务" : String.valueOf(kind));
        }
        if (code.length() >= 27) {
            out.put("serviceId", code.substring(23, 27));
        }
        return out;
    }

    private static JSONObject parseLabel(String json) {
        try {
            JSONObject o = JSON.parseObject(json.trim());
            if (o == null) {
                return null;
            }
            if (o.get("AIGC") instanceof JSONObject inner) {
                o = inner;
            }
            return o.containsKey("Label") ? o : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ containers

    private static void jpeg(byte[] b, List<byte[]> out, boolean[] c2pa) {
        int i = 2;
        while (i + 4 <= b.length && (b[i] & 0xFF) == 0xFF) {
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xD9 || marker == 0xDA) {
                break;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                i += 2;
                continue;
            }
            int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            int start = i + 4;
            int end = Math.min(b.length, i + 2 + len);
            if (len < 2 || start > end) {
                break;
            }
            if ((marker >= 0xE0 && marker <= 0xEF) || marker == 0xFE) {
                byte[] payload = slice(b, start, Math.min(end, start + MAX_SEGMENT));
                if (marker == 0xEB && indexOf(payload, "c2pa".getBytes(StandardCharsets.US_ASCII)) >= 0) {
                    c2pa[0] = true;
                }
                out.add(payload);
            }
            i = end;
        }
    }

    private static void png(byte[] b, List<byte[]> out, boolean[] c2pa) {
        int i = 8;
        while (i + 8 <= b.length) {
            int len = ByteBuffer.wrap(b, i, 4).getInt();
            String type = new String(b, i + 4, 4, StandardCharsets.US_ASCII);
            int start = i + 8;
            int end = start + len;
            if (len < 0 || end > b.length) {
                break;
            }
            switch (type) {
                case "tEXt", "eXIf" -> out.add(slice(b, start, Math.min(end, start + MAX_SEGMENT)));
                case "zTXt" -> {
                    int nul = indexOfByte(b, start, end, (byte) 0);
                    if (nul > 0 && nul + 2 <= end) {
                        byte[] key = slice(b, start, nul);
                        out.add(concat(key, new byte[] {'\n'}, inflate(slice(b, nul + 2, end))));
                    }
                }
                case "iTXt" -> {
                    int nul = indexOfByte(b, start, end, (byte) 0);
                    if (nul > 0 && nul + 3 <= end) {
                        boolean compressed = b[nul + 1] == 1;
                        int p = indexOfByte(b, nul + 3, end, (byte) 0);
                        p = p < 0 ? end : indexOfByte(b, p + 1, end, (byte) 0);
                        int textStart = p < 0 ? end : p + 1;
                        byte[] key = slice(b, start, nul);
                        byte[] value = slice(b, textStart, end);
                        out.add(concat(key, new byte[] {'\n'}, compressed ? inflate(value) : value));
                    }
                }
                case "caBX" -> c2pa[0] = true;
                case "IEND" -> {
                    return;
                }
                default -> {
                    // pixel data and other chunks are not metadata
                }
            }
            i = end + 4;
        }
    }

    private static void riff(byte[] b, List<byte[]> out, boolean[] c2pa) {
        int i = 12;
        while (i + 8 <= b.length) {
            String fourcc = new String(b, i, 4, StandardCharsets.US_ASCII);
            int len = ByteBuffer.wrap(b, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            int start = i + 8;
            int end = start + len;
            if (len < 0 || end > b.length) {
                break;
            }
            if ("XMP ".equals(fourcc) || "EXIF".equals(fourcc)) {
                out.add(slice(b, start, Math.min(end, start + MAX_SEGMENT)));
            } else if ("C2PA".equals(fourcc)) {
                c2pa[0] = true;
            }
            i = end + (len & 1);
        }
    }

    private static final Set<String> BMFF_CONTAINERS = Set.of("moov", "trak", "mdia", "minf", "udta", "meta", "ilst",
            "iprp", "ipco", "edts", "dinf", "moof", "traf");
    private static final Set<String> BMFF_SKIP = Set.of("mdat", "stbl", "free", "skip", "wide", "idat");

    private static void bmff(byte[] b, int from, int to, int depth, List<byte[]> out, boolean[] c2pa) {
        int i = from;
        while (i + 8 <= to && depth < 8) {
            long size = ByteBuffer.wrap(b, i, 4).getInt() & 0xFFFFFFFFL;
            String type = new String(b, i + 4, 4, StandardCharsets.ISO_8859_1);
            int header = 8;
            if (size == 1 && i + 16 <= to) {
                size = ByteBuffer.wrap(b, i + 8, 8).getLong();
                header = 16;
            } else if (size == 0) {
                size = to - i;
            }
            if (size < header || i + size > to) {
                break;
            }
            int start = i + header;
            int end = (int) (i + size);
            if (BMFF_SKIP.contains(type)) {
                // pixel / sample data
            } else if ("uuid".equals(type) && end - start >= 16) {
                byte[] id = slice(b, start, start + 16);
                if (java.util.Arrays.equals(id, C2PA_UUID)) {
                    c2pa[0] = true;
                } else {
                    out.add(slice(b, start + 16, Math.min(end, start + 16 + MAX_SEGMENT)));
                }
            } else if (BMFF_CONTAINERS.contains(type) || (depth > 0 && "ilst".equals(type))) {
                int childStart = start;
                // ISO 'meta' is a full box (4 bytes version / flags); QuickTime 'meta' is not.
                if ("meta".equals(type) && end - start >= 12 && ByteBuffer.wrap(b, start, 4).getInt() == 0) {
                    childStart = start + 4;
                }
                bmff(b, childStart, end, depth + 1, out, c2pa);
            } else if (end - start > 0 && end - start <= MAX_SEGMENT) {
                // Leaf boxes inside udta / meta / ilst: XMP_, ©too, ©cmt, keys, data, AIGC ...
                if (depth > 0 || "XMP_".equals(type)) {
                    out.add(concat(type.getBytes(StandardCharsets.ISO_8859_1), new byte[] {'\n'}, slice(b, start, end)));
                }
            }
            i = end;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static boolean isJpeg(byte[] b) {
        return b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8;
    }

    private static boolean isPng(byte[] b) {
        return b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    private static boolean isRiff(byte[] b, String form) {
        return b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && form.equals(new String(b, 8, 4, StandardCharsets.US_ASCII));
    }

    /** UTF-8 when valid (XMP, JSON), else Latin-1 so byte patterns still match. */
    private static String decode(byte[] seg) {
        String utf8 = new String(seg, StandardCharsets.UTF_8);
        return utf8.indexOf('\uFFFD') >= 0 && seg.length > 0 ? utf8 + "\n" + new String(seg, StandardCharsets.ISO_8859_1)
                : utf8;
    }

    private static String unescapeXml(String s) {
        return s.replace("&quot;", "\"")
                .replace("&#34;", "\"")
                .replace("&#x22;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    private static boolean containsWord(String text, String word) {
        int i = text.indexOf(word);
        while (i >= 0) {
            boolean leftOk = i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1)) || isCjk(word.charAt(0));
            int j = i + word.length();
            boolean rightOk = j >= text.length() || !Character.isLetter(text.charAt(j)) || isCjk(word.charAt(word.length() - 1));
            if (leftOk && rightOk) {
                return true;
            }
            i = text.indexOf(word, i + 1);
        }
        return false;
    }

    private static boolean isCjk(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    private static byte[] inflate(byte[] data) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!inflater.finished() && out.size() < MAX_SEGMENT) {
                int n = inflater.inflate(buf);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        } finally {
            inflater.end();
        }
    }

    private static byte[] slice(byte[] b, int from, int to) {
        return java.util.Arrays.copyOfRange(b, Math.max(0, from), Math.max(Math.max(0, from), Math.min(b.length, to)));
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }

    private static int indexOfByte(byte[] b, int from, int to, byte v) {
        for (int i = from; i < to; i++) {
            if (b[i] == v) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer: for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}

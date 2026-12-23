package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionRecord;
import com.iflytek.astron.console.hub.mapper.aigc.AigcDetectionRecordMapper;
import com.iflytek.astron.console.toolkit.util.S3Util;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.fontbox.ttf.TrueTypeCollection;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Renders the detection report PDF for law firms and loss adjusters: the examined file and its
 * SHA-256, the three-level conclusion with its basis, every detector's result, coverage and
 * limitations, method notes, a disclaimer and a signature / seal block for an appraisal
 * institution.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcReportService {

    private static final List<String> FONT_CANDIDATES = List.of(
            "/System/Library/Fonts/STHeiti Medium.ttc",
            "/System/Library/Fonts/STHeiti Light.ttc",
            "/System/Library/Fonts/Supplemental/Arial Unicode.ttf",
            "/usr/share/fonts/truetype/wqy/wqy-microhei.ttc",
            "/usr/share/fonts/wqy-microhei/wqy-microhei.ttc",
            "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc",
            "/usr/share/fonts/wqy-zenhei/wqy-zenhei.ttc",
            "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf",
            "/usr/share/fonts/google-droid/DroidSansFallbackFull.ttf",
            "C:/Windows/Fonts/simhei.ttf");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AigcProperties props;
    private final AigcDetectionService detectionService;
    private final AigcDetectionRecordMapper recordMapper;
    private final S3Util s3Util;
    private final ExternalTools tools;

    public record Report(String reportNo, String url, int pages, long bytes) {}

    /**
     * Generates (or regenerates) the report of a concluded record and stores its link on the record.
     */
    public Report generate(Long recordId, String uid) {
        AigcDetectionRecord record = detectionService.owned(recordId, uid);
        if (StringUtils.isBlank(record.getVerdict())) {
            detectionService.conclude(recordId, uid);
            record = detectionService.owned(recordId, uid);
        }
        JSONObject view = detectionService.view(recordId, uid, true);
        String reportNo = "AIGC-" + record.getCreateTime().format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + String.format(Locale.ROOT, "%06d", recordId);
        long start = System.currentTimeMillis();
        byte[] pdf;
        int pages;
        try {
            byte[] thumb = thumbnail(record);
            RenderResult rr = render(reportNo, record, view, thumb);
            pdf = rr.bytes();
            pages = rr.pages();
        } catch (IOException e) {
            log.warn("AIGC report render failed, recordId={}, errorType={}, msg={}", recordId, e.getClass().getSimpleName(), e.getMessage());
            throw new IllegalStateException("生成 PDF 报告失败：" + e.getMessage());
        }
        String key = "aigc-reports/" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "/" + reportNo + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".pdf";
        s3Util.putObject(key, pdf, "application/pdf");
        String url = s3Util.getS3Url(key);
        record.setReportKey(key);
        record.setReportUrl(url);
        record.setUpdateTime(LocalDateTime.now());
        recordMapper.updateById(record);
        log.info("AIGC report generated, recordId={}, reportNo={}, pages={}, bytes={}, costMs={}", recordId, reportNo, pages,
                pdf.length, System.currentTimeMillis() - start);
        return new Report(reportNo, url, pages, pdf.length);
    }

    private record RenderResult(byte[] bytes, int pages) {}

    private RenderResult render(String reportNo, AigcDetectionRecord record, JSONObject view, byte[] thumb) throws IOException {
        try (PDDocument doc = new PDDocument(); FontHandle fh = loadFont(doc)) {
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setTitle("AIGC 内容真实性检测报告 " + reportNo);
            info.setAuthor(props.getReport().getIssuer());
            info.setSubject("SHA-256 " + record.getSha256());
            Writer w = new Writer(doc, fh.font(), reportNo, record.getSha256());
            JSONObject detail = view.getJSONObject("verdictDetail") == null ? new JSONObject() : view.getJSONObject("verdictDetail");

            w.title("AIGC 内容真实性检测报告");
            w.center(props.getReport().getIssuer(), 11, Writer.GREY);
            w.gap(6);
            w.kv("报告编号", reportNo);
            w.kv("出具时间", LocalDateTime.now().format(TIME));
            w.gap(8);

            w.heading("一、检测对象");
            JSONObject media = view.getJSONObject("mediaInfo") == null ? new JSONObject() : view.getJSONObject("mediaInfo");
            w.kv("文件名称", record.getFileName());
            w.kv("文件类型", ("VIDEO".equals(record.getMediaType()) ? "视频" : "图片") + "（" + StringUtils.defaultString(record.getMime()) + "）");
            w.kv("文件大小", humanSize(record.getFileSize()));
            String dims = media.getInteger("width") == null ? "" : media.getInteger("width") + " × " + media.getInteger("height");
            if (media.getDouble("durationSec") != null && "VIDEO".equals(record.getMediaType())) {
                dims += (dims.isEmpty() ? "" : "，") + String.format(Locale.ROOT, "时长 %.1f 秒", media.getDouble("durationSec"));
            }
            if (!dims.isEmpty()) {
                w.kv("画面参数", dims);
            }
            w.kv("SHA-256", record.getSha256());
            w.kv("送检时间", record.getCreateTime() == null ? "" : record.getCreateTime().format(TIME));
            w.kv("送检渠道", channelLabel(record.getChannel()));
            if (StringUtils.isNotBlank(record.getSourceUrl()) && !record.getSourceUrl().contains("aigc-evidence/")) {
                w.kv("来源地址", StringUtils.abbreviate(record.getSourceUrl(), 300));
            }
            w.kv("留存副本", "检测文件副本已按 SHA-256 留存于平台对象存储（" + record.getEvidenceKey() + "），可据哈希值核对送检文件是否一致。");
            if (thumb != null) {
                w.image(doc, thumb, 220, 160);
            }
            w.gap(6);

            w.heading("二、检测结论");
            w.verdictBox(record.getVerdict(), detail.getString("confidenceLabel"), detail.getString("headline"));
            w.gap(4);

            w.heading("三、判断依据");
            bullets(w, detail.getJSONArray("basis"));
            JSONArray conflicts = detail.getJSONArray("conflicts");
            if (conflicts != null && !conflicts.isEmpty()) {
                w.paragraph("与结论不一致的检测项：", 10, 0, Writer.DARK);
                bullets(w, conflicts);
            }
            w.gap(4);

            w.heading("四、检测明细");
            JSONArray findings = view.getJSONArray("findings");
            for (String dim : List.of(Aigc.MARK, Aigc.FACE_SWAP, Aigc.GENERATION)) {
                w.subheading(Aigc.DIMENSION_LABELS.get(dim));
                boolean any = false;
                for (int i = 0; findings != null && i < findings.size(); i++) {
                    JSONObject f = findings.getJSONObject(i);
                    if (!dim.equals(f.getString("dimension"))) {
                        continue;
                    }
                    any = true;
                    String score = f.getDouble("score") == null ? "" : String.format(Locale.ROOT, "，分值 %.2f", f.getDouble("score"));
                    String version = StringUtils.isBlank(f.getString("version")) ? "" : "，版本 " + f.getString("version");
                    w.finding(f.getString("label"), f.getString("statusLabel") + score + version, f.getString("status"),
                            f.getString("summary"));
                }
                if (!any) {
                    w.paragraph("未执行该维度的检测。", 10, 12, Writer.GREY);
                }
            }
            w.gap(4);

            w.heading("五、检测覆盖与局限");
            JSONObject coverage = detail.getJSONObject("coverage");
            if (coverage != null) {
                for (String dim : List.of(Aigc.MARK, Aigc.FACE_SWAP, Aigc.GENERATION)) {
                    JSONObject c = coverage.getJSONObject(dim);
                    if (c == null) {
                        continue;
                    }
                    w.paragraph(c.getString("label") + "：已执行 " + join(c.getJSONArray("ran")) + "；不适用 "
                            + join(c.getJSONArray("notApplicable")) + "；未接入 / 失败 " + join(c.getJSONArray("missing")) + "。",
                            10, 0, Writer.DARK);
                }
            }
            bullets(w, detail.getJSONArray("limitations"));
            JSONArray advice = detail.getJSONArray("advice");
            if (advice != null && !advice.isEmpty()) {
                w.paragraph("建议：", 10, 0, Writer.DARK);
                bullets(w, advice);
            }
            w.gap(4);

            w.heading("六、检测方法");
            w.paragraph("1. 读标识：读取并校验 C2PA 内容凭证（Content Authenticity Initiative 官方工具 c2patool）；解析 GB 45438-2025《网络安全技术 人工智能生成合成内容标识方法》规定的元数据隐式标识；检查 IPTC 数字来源类型、EXIF 及生成工具参数；调用阿里云内容安全 AIGC 标识检测。SynthID 像素水印仅 Google 可检测，需另行在 synthid.com 复核。",
                    10, 0, Writer.DARK);
            w.paragraph("2. 查换脸：调用腾讯云人脸核身 DetectAIFakeFaces（换脸甄别）检测人脸是否经 AI 换脸或合成；视频超过接口限制时截取开头片段送检。", 10, 0, Writer.DARK);
            w.paragraph("3. 查全生成：调用自部署的开源检测模型（Skyra 伪迹推理、DeCoF 帧一致性等）和阿里云 AIGC 生成检测，判断画面是否整体由 AI 生成。", 10, 0, Writer.DARK);
            w.paragraph("4. 结论规则：任一检测项有确证（标识声明、生成参数、高风险换脸或模型高分）判为「不可信」；无可疑且有足够的独立检测项判为「可信」；仅有可疑信号、结果冲突或检测项不足判为「无法判定」。规则固定，同一组检测结果得出同一结论。", 10, 0, Writer.DARK);
            w.gap(4);

            w.heading("七、声明");
            w.paragraph("1. 本报告仅对送检文件（以上 SHA-256 所指文件）负责，结论基于出具时可用的检测技术与模型版本。", 10, 0, Writer.DARK);
            w.paragraph("2. AI 生成检测存在误判和漏检的可能；未检出异常不等于证明内容真实，检出可疑也不等于证明内容伪造。", 10, 0, Writer.DARK);
            w.paragraph("3. 本报告为技术检测意见，不构成司法鉴定意见。如需作为证据使用，应由具备相应资质的鉴定机构审核并签章。", 10, 0, Writer.DARK);

            if (props.getReport().isSignatureBlock()) {
                w.signatureBlock();
            }
            w.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return new RenderResult(out.toByteArray(), doc.getNumberOfPages());
        }
    }

    private static void bullets(Writer w, JSONArray items) throws IOException {
        if (items == null || items.isEmpty()) {
            w.paragraph("无。", 10, 12, Writer.GREY);
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            w.paragraph("• " + items.getString(i), 10, 12, Writer.DARK);
        }
    }

    private byte[] thumbnail(AigcDetectionRecord record) {
        try {
            byte[] bytes = detectionService.evidenceBytes(record);
            String ext = StringUtils.substringAfterLast(record.getEvidenceKey(), ".");
            boolean direct = "IMAGE".equals(record.getMediaType()) && ("jpg".equals(ext) || "png".equals(ext));
            if (direct) {
                return bytes;
            }
            if (!tools.hasFfmpeg()) {
                return null;
            }
            Path tmp = Files.createTempFile("aigc-thumb-", "." + ext);
            try {
                Files.write(tmp, bytes);
                if ("VIDEO".equals(record.getMediaType())) {
                    JSONObject info = StringUtils.isBlank(record.getMediaInfo()) ? new JSONObject() : JSON.parseObject(record.getMediaInfo());
                    Double d = info.getDouble("durationSec");
                    return tools.frame(tmp, d == null ? 0 : Math.min(1.0, d / 2), 640);
                }
                return tools.toJpeg(tmp, 640);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            log.info("AIGC report thumbnail skipped, recordId={}, errorType={}", record.getId(), e.getClass().getSimpleName());
            return null;
        }
    }

    // ------------------------------------------------------------------ font

    private record FontHandle(PDFont font, Closeable owner) implements Closeable {

    @Override
    public void close() throws IOException {
        if (owner != null) {
            owner.close();
        }
    }

    }

    private FontHandle loadFont(PDDocument doc) throws IOException {
        List<String> candidates = new ArrayList<>();
        if (StringUtils.isNotBlank(props.getReport().getFontPath())) {
            candidates.add(props.getReport().getFontPath());
        }
        candidates.addAll(FONT_CANDIDATES);
        for (String path : candidates) {
            File f = new File(path);
            if (!f.isFile()) {
                continue;
            }
            try {
                if (path.toLowerCase(Locale.ROOT).endsWith(".ttc")) {
                    TrueTypeCollection ttc = new TrueTypeCollection(f);
                    TrueTypeFont[] first = new TrueTypeFont[1];
                    ttc.processAllFonts(font -> {
                        if (first[0] == null) {
                            first[0] = font;
                        }
                    });
                    if (first[0] == null) {
                        ttc.close();
                        continue;
                    }
                    return new FontHandle(PDType0Font.load(doc, first[0], true), ttc);
                }
                return new FontHandle(PDType0Font.load(doc, f), null);
            } catch (IOException | RuntimeException e) {
                log.warn("Report font not usable, path={}, errorType={}", path, e.getClass().getSimpleName());
            }
        }
        throw new IOException("未找到可用的中文字体，请设置 astron.aigc.report.font-path（TrueType .ttf / .ttc，如 wqy-microhei.ttc）");
    }

    // ------------------------------------------------------------------ helpers

    private static String humanSize(Long bytes) {
        if (bytes == null) {
            return "";
        }
        if (bytes >= 1024 * 1024) {
            return String.format(Locale.ROOT, "%.2f MB（%d 字节）", bytes / 1024.0 / 1024.0, bytes);
        }
        return String.format(Locale.ROOT, "%.1f KB（%d 字节）", bytes / 1024.0, bytes);
    }

    private static String channelLabel(String channel) {
        return switch (StringUtils.defaultString(channel)) {
            case "CHAT" -> "智能体对话上传";
            case "CONSOLE" -> "控制台上传";
            case "API" -> "开放接口";
            case "BATCH" -> "批量任务";
            default -> StringUtils.defaultString(channel);
        };
    }

    private static String join(JSONArray arr) {
        if (arr == null || arr.isEmpty()) {
            return "无";
        }
        List<String> out = new ArrayList<>();
        arr.forEach(o -> out.add(String.valueOf(o)));
        return String.join("、", out);
    }

    /** Minimal flowing layout on A4 pages: wrapping CJK text, page breaks, header and footer. */
    private static final class Writer {
        static final float[] DARK = {0.13f, 0.13f, 0.13f};
        static final float[] GREY = {0.45f, 0.45f, 0.45f};
        private static final float MARGIN = 50;
        private static final float WIDTH = PDRectangle.A4.getWidth();
        private static final float HEIGHT = PDRectangle.A4.getHeight();
        private static final float CONTENT = WIDTH - 2 * MARGIN;

        private final PDDocument doc;
        private final PDFont font;
        private final String reportNo;
        private final String sha256;
        private final Map<Integer, Boolean> glyphs = new HashMap<>();
        private final List<PDPage> pages = new ArrayList<>();
        private PDPageContentStream cs;
        private float y;

        Writer(PDDocument doc, PDFont font, String reportNo, String sha256) throws IOException {
            this.doc = doc;
            this.font = font;
            this.reportNo = reportNo;
            this.sha256 = sha256;
            newPage();
        }

        void title(String text) throws IOException {
            center(text, 20, DARK);
            gap(4);
        }

        void center(String text, float size, float[] color) throws IOException {
            String t = clean(text);
            ensure(size + 8);
            float w = width(t, size);
            write(t, (WIDTH - w) / 2, y - size, size, color);
            y -= size + 8;
        }

        void heading(String text) throws IOException {
            ensure(40);
            gap(6);
            cs.setNonStrokingColor(0.16f, 0.36f, 0.75f);
            cs.addRect(MARGIN, y - 15, 4, 15);
            cs.fill();
            write(clean(text), MARGIN + 10, y - 13, 13, DARK);
            y -= 24;
        }

        void subheading(String text) throws IOException {
            ensure(24);
            write(clean(text), MARGIN, y - 11, 11, new float[] {0.16f, 0.36f, 0.75f});
            y -= 18;
        }

        void kv(String key, String value) throws IOException {
            float size = 10;
            float keyWidth = 70;
            List<String> lines = wrap(clean(value), size, CONTENT - keyWidth);
            ensure((size + 5) * Math.max(1, lines.size()));
            write(clean(key), MARGIN, y - size, size, GREY);
            for (String line : lines) {
                ensure(size + 5);
                write(line, MARGIN + keyWidth, y - size, size, DARK);
                y -= size + 5;
            }
            if (lines.isEmpty()) {
                y -= size + 5;
            }
        }

        void paragraph(String text, float size, float indent, float[] color) throws IOException {
            for (String line : wrap(clean(text), size, CONTENT - indent)) {
                ensure(size + 5);
                write(line, MARGIN + indent, y - size, size, color);
                y -= size + 5;
            }
            y -= 2;
        }

        void finding(String label, String status, String statusCode, String summary) throws IOException {
            ensure(34);
            float[] color = switch (StringUtils.defaultString(statusCode)) {
                case Aigc.HIT -> new float[] {0.80f, 0.15f, 0.15f};
                case Aigc.SUSPECT -> new float[] {0.85f, 0.50f, 0.05f};
                case Aigc.CLEAR -> new float[] {0.10f, 0.55f, 0.25f};
                default -> GREY;
            };
            write(clean(label), MARGIN + 12, y - 10, 10, DARK);
            write(clean("［" + status + "］"), MARGIN + 12 + width(clean(label), 10) + 6, y - 10, 10, color);
            y -= 15;
            paragraph(summary, 9.5f, 24, GREY);
        }

        void verdictBox(String verdict, String confidence, String headline) throws IOException {
            float[] color = switch (StringUtils.defaultString(verdict)) {
                case Aigc.NOT_CREDIBLE -> new float[] {0.80f, 0.15f, 0.15f};
                case Aigc.CREDIBLE -> new float[] {0.10f, 0.55f, 0.25f};
                default -> new float[] {0.85f, 0.50f, 0.05f};
            };
            List<String> lines = wrap(clean(headline), 10.5f, CONTENT - 150);
            float h = Math.max(56, 22 + lines.size() * 15);
            ensure(h + 8);
            cs.setNonStrokingColor(color[0] * 0.15f + 0.85f, color[1] * 0.15f + 0.85f, color[2] * 0.15f + 0.85f);
            cs.addRect(MARGIN, y - h, CONTENT, h);
            cs.fill();
            cs.setNonStrokingColor(color[0], color[1], color[2]);
            cs.addRect(MARGIN, y - h, 5, h);
            cs.fill();
            String label = Aigc.label(Aigc.VERDICT_LABELS, verdict);
            write(clean(label), MARGIN + 18, y - 30, 22, color);
            write(clean("置信度：" + StringUtils.defaultIfBlank(confidence, "—")), MARGIN + 18, y - 47, 9.5f, GREY);
            float ty = y - 20;
            for (String line : lines) {
                write(line, MARGIN + 140, ty, 10.5f, DARK);
                ty -= 15;
            }
            y -= h + 6;
        }

        void image(PDDocument d, byte[] bytes, float maxW, float maxH) {
            try {
                PDImageXObject img = PDImageXObject.createFromByteArray(d, bytes, "thumb");
                float scale = Math.min(maxW / img.getWidth(), maxH / img.getHeight());
                float w = img.getWidth() * scale;
                float h = img.getHeight() * scale;
                ensure(h + 24);
                cs.drawImage(img, MARGIN + 70, y - h - 4, w, h);
                y -= h + 8;
                write(clean("送检画面（缩略图）"), MARGIN + 70, y - 9, 9, GREY);
                y -= 14;
            } catch (Exception e) {
                // thumbnails are optional
            }
        }

        void signatureBlock() throws IOException {
            ensure(130);
            gap(14);
            cs.setStrokingColor(0.6f, 0.6f, 0.6f);
            cs.setLineWidth(0.6f);
            cs.addRect(MARGIN, y - 110, CONTENT, 110);
            cs.stroke();
            write(clean("鉴定 / 审核签章"), MARGIN + 12, y - 20, 11, DARK);
            write(clean("鉴定机构（盖章）：____________________"), MARGIN + 12, y - 48, 10, DARK);
            write(clean("鉴定人 / 审核人签字：____________________"), MARGIN + 12, y - 72, 10, DARK);
            write(clean("日期：______ 年 ____ 月 ____ 日"), MARGIN + 12, y - 96, 10, DARK);
            write(clean("（未经鉴定机构签章的报告仅供参考）"), MARGIN + CONTENT - 200, y - 96, 9, GREY);
            y -= 120;
        }

        void gap(float h) {
            y -= h;
        }

        void finish() throws IOException {
            cs.close();
            int total = pages.size();
            for (int i = 0; i < total; i++) {
                try (PDPageContentStream c = new PDPageContentStream(doc, pages.get(i), PDPageContentStream.AppendMode.APPEND, true)) {
                    String footer = clean(reportNo + "  ·  SHA-256 " + StringUtils.left(sha256, 16) + "…  ·  第 " + (i + 1) + " / " + total + " 页");
                    c.beginText();
                    c.setFont(font, 8);
                    c.setNonStrokingColor(GREY[0], GREY[1], GREY[2]);
                    c.newLineAtOffset((WIDTH - width(footer, 8)) / 2, 28);
                    c.showText(footer);
                    c.endText();
                }
            }
        }

        private void ensure(float h) throws IOException {
            if (y - h < MARGIN + 20) {
                newPage();
            }
        }

        private void newPage() throws IOException {
            if (cs != null) {
                cs.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            pages.add(page);
            cs = new PDPageContentStream(doc, page);
            y = HEIGHT - MARGIN;
            if (pages.size() > 1) {
                write(clean("AIGC 内容真实性检测报告  " + reportNo), MARGIN, y - 8, 8, GREY);
                y -= 22;
            }
        }

        private void write(String text, float x, float baseline, float size, float[] color) throws IOException {
            if (text.isEmpty()) {
                return;
            }
            cs.beginText();
            cs.setFont(font, size);
            cs.setNonStrokingColor(color[0], color[1], color[2]);
            cs.newLineAtOffset(x, baseline);
            cs.showText(text);
            cs.endText();
        }

        private float width(String text, float size) throws IOException {
            return font.getStringWidth(text) / 1000f * size;
        }

        private List<String> wrap(String text, float size, float maxWidth) throws IOException {
            List<String> lines = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            float w = 0;
            for (int i = 0; i < text.length();) {
                int cp = text.codePointAt(i);
                String ch = new String(Character.toChars(cp));
                float cw = width(ch, size);
                if (w + cw > maxWidth && line.length() > 0) {
                    lines.add(line.toString());
                    line.setLength(0);
                    w = 0;
                }
                line.append(ch);
                w += cw;
                i += Character.charCount(cp);
            }
            if (line.length() > 0) {
                lines.add(line.toString());
            }
            return lines;
        }

        /** Drops control characters and replaces glyphs the font lacks. */
        private String clean(String text) {
            if (text == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').codePoints().forEach(cp -> {
                if (Character.isISOControl(cp)) {
                    return;
                }
                boolean ok = glyphs.computeIfAbsent(cp, c -> {
                    try {
                        font.encode(new String(Character.toChars(c)));
                        return true;
                    } catch (Exception e) {
                        return false;
                    }
                });
                sb.append(ok ? new String(Character.toChars(cp)) : "?");
            });
            return sb.toString();
        }
    }
}

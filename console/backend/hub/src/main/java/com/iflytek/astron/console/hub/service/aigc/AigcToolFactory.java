package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionRecord;
import com.iflytek.astron.console.hub.service.chat.springai.ChatToolContext;
import com.iflytek.astron.console.hub.service.chat.springai.ParallelToolCalls;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Opt-in tool group {@code aigc_detect}: lets an agent team examine uploaded images and videos.
 * {@code aigc_media} registers a file, {@code aigc_detect} runs one detection dimension (so each
 * expert owns one), and {@code aigc_verdict} gives the rule-based three-level conclusion, the PDF
 * report and human review. All records are scoped to the chatting user.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcToolFactory {

    public static final String GROUP = "aigc_detect";
    private static final int MAX_RESULT_CHARS = 12_000;
    private static final int EVIDENCE_CHARS = 1_500;

    private final AigcDetectionService detectionService;
    private final AigcReportService reportService;
    private final AigcQuotaService quotaService;

    public List<ToolCallback> create(ChatToolContext context) {
        return List.of(
                new AigcTool("aigc_media", "AIGC 送检", MEDIA_DESC, MEDIA_SCHEMA, context, (uid, args) -> media(uid, args, context)),
                new ParallelAigcTool("aigc_detect", "AIGC 检测", DETECT_DESC, DETECT_SCHEMA, context, this::detect),
                new AigcTool("aigc_verdict", "AIGC 结论", VERDICT_DESC, VERDICT_SCHEMA, context,
                        (uid, args) -> verdict(uid, args, context)));
    }

    /** Per-user facts appended to the system prompt: connected detectors and today's free checks. */
    public String contextPrompt(String uid) {
        StringBuilder sb = new StringBuilder("\n\n## AIGC 检测环境（系统注入）\n");
        JSONArray caps = detectionService.capabilities();
        for (int i = 0; i < caps.size(); i++) {
            JSONObject c = caps.getJSONObject(i);
            sb.append("- ")
                    .append(Aigc.DIMENSION_LABELS.get(c.getString("dimension")))
                    .append(" / ")
                    .append(c.getString("label"))
                    .append("：")
                    .append(c.getBooleanValue("connected") ? "已接入" : "未接入")
                    .append("（")
                    .append(c.getString("note"))
                    .append("）\n");
        }
        AigcQuotaService.Usage usage = quotaService.chatUsage(uid);
        sb.append("- 当前用户今日检测：")
                .append(usage.unlimited() ? "不限次数" : "已用 " + usage.used() + " / " + usage.limit() + " 次")
                .append("（同一文件当天重复检测不计次）\n");
        sb.append("- 未接入的检测项会在结果里标为「未接入」，结论规则会据此降为「无法判定」，不要自行补判。\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ aigc_media

    private static final String MEDIA_DESC = "AIGC 送检与记录。open：登记待检测文件（url 取自用户消息里【用户本轮上传的文件】或用户给的公开链接），返回 recordId；"
            + "同一文件 24 小时内重复送检会复用原记录和已有结果。get：查看某条记录的全部检测结果和结论；list：最近的检测记录；"
            + "quota：今日免费检测次数；capabilities：各检测项是否已接入。";
    private static final String MEDIA_SCHEMA = """
            {"type":"object","properties":{
            "action":{"type":"string","enum":["open","get","list","quota","capabilities"]},
            "url":{"type":"string","description":"open：文件地址（平台上传文件或公开 http(s) 链接）"},
            "fileName":{"type":"string","description":"open：文件名，可选"},
            "recordId":{"type":"integer","description":"get：检测记录 id"}
            },"required":["action"]}""";

    private Object media(String uid, JSONObject args, ChatToolContext context) {
        String action = action(args);
        return switch (action) {
            case "open" -> {
                AigcDetectionRecord r = detectionService.open(AigcDetectionService.Source.builder()
                        .uid(uid)
                        .channel(AigcDetectionRecord.CHANNEL_CHAT)
                        .url(args.getString("url"))
                        .fileName(args.getString("fileName"))
                        .botId(context.getBotId())
                        .quotaOwner("chat:" + uid)
                        .quotaLimit(quotaService.chatLimit(uid))
                        .build());
                JSONObject out = detectionService.recordJson(r);
                boolean reused = StringUtils.isNotBlank(r.getVerdict()) || !detectionService.latestFindings(r.getId()).isEmpty();
                out.put("reused", reused);
                out.put("next", reused ? "该文件已检测过，可直接用 aigc_media get 查看，或按需对缺失维度调用 aigc_detect。"
                        : "用 aigc_detect 按维度检测（marks / faceswap / generation），或 all 一次完成并给出结论。");
                yield out;
            }
            case "get" -> abbreviateEvidence(detectionService.view(args.getLong("recordId"), uid, true));
            case "list" -> {
                JSONArray out = new JSONArray();
                for (AigcDetectionRecord r : detectionService.list(uid, 10)) {
                    out.add(detectionService.recordJson(r));
                }
                yield out;
            }
            case "quota" -> {
                AigcQuotaService.Usage u = quotaService.chatUsage(uid);
                yield new JSONObject().fluentPut("used", u.used()).fluentPut("limit", u.limit())
                        .fluentPut("remaining", u.remaining()).fluentPut("unlimited", u.unlimited());
            }
            case "capabilities" -> detectionService.capabilities();
            default -> throw new IllegalArgumentException("action 只能是 open / get / list / quota / capabilities");
        };
    }

    // ------------------------------------------------------------------ aigc_detect

    private static final String DETECT_DESC = "对已登记的文件执行检测（recordId 来自 aigc_media open）。dimension："
            + "marks 读标识（C2PA 内容凭证、GB 45438 隐式标识、IPTC / EXIF 元数据与生成工具痕迹、SynthID 提示、阿里云 AIGC 标识检测）；"
            + "faceswap 查换脸（腾讯云换脸甄别）；generation 查全生成（自部署 Skyra / DeCoF 等模型与阿里云 AIGC 生成检测）；"
            + "all 三个维度一起检测并直接给出三档结论（适合个人快速查询）。已完成的检测项不重复调用，force=true 强制重测。";
    private static final String DETECT_SCHEMA = """
            {"type":"object","properties":{
            "recordId":{"type":"integer"},
            "dimension":{"type":"string","enum":["marks","faceswap","generation","all"]},
            "force":{"type":"boolean","description":"重新调用已完成的检测项，默认 false"}
            },"required":["recordId","dimension"]}""";

    private Object detect(String uid, JSONObject args) {
        Long recordId = args.getLong("recordId");
        String dimension = StringUtils.lowerCase(StringUtils.defaultString(args.getString("dimension")), Locale.ROOT);
        Set<String> dims = switch (dimension) {
            case "marks", "mark" -> Set.of(Aigc.MARK);
            case "faceswap", "face_swap", "face" -> Set.of(Aigc.FACE_SWAP);
            case "generation" -> Set.of(Aigc.GENERATION);
            case "all" -> AigcDetectionService.ALL_DIMENSIONS;
            default -> throw new IllegalArgumentException("dimension 只能是 marks / faceswap / generation / all");
        };
        List<DetectorResult> results = detectionService.run(recordId, uid, dims, args.getBooleanValue("force"));
        JSONArray findings = new JSONArray();
        for (DetectorResult r : results) {
            JSONObject f = AigcDetectionService.findingJson(r, true);
            f.put("evidence", StringUtils.abbreviate(JSON.toJSONString(r.evidence()), EVIDENCE_CHARS));
            findings.add(f);
        }
        JSONObject out = new JSONObject().fluentPut("recordId", recordId)
                .fluentPut("dimension", dimension)
                .fluentPut("findings", findings);
        if ("all".equals(dimension)) {
            out.put("verdict", detectionService.conclude(recordId, uid).toJson());
        }
        return out;
    }

    // ------------------------------------------------------------------ aigc_verdict

    private static final String VERDICT_DESC = "三档结论与报告。conclude：按固定规则汇总全部检测结果，给出可信 / 不可信 / 无法判定、置信度、判断依据、冲突项和局限"
            + "（结论以此为准，不要自行改判）；report：生成 PDF 检测报告（含文件 SHA-256、各项检测明细、鉴定机构签章栏），返回下载链接；"
            + "review：记录人工复核结论（label=AI / REAL / UNSURE，可填 generator 生成工具），作为样本用于更新检测模型。";
    private static final String VERDICT_SCHEMA = """
            {"type":"object","properties":{
            "action":{"type":"string","enum":["conclude","report","review"]},
            "recordId":{"type":"integer"},
            "label":{"type":"string","enum":["AI","REAL","UNSURE"],"description":"review：人工复核结论"},
            "generator":{"type":"string","description":"review：生成工具，如 可灵 / 即梦 / 海螺 / Sora"},
            "note":{"type":"string","description":"review：复核说明"}
            },"required":["action","recordId"]}""";

    private Object verdict(String uid, JSONObject args, ChatToolContext context) {
        String action = action(args);
        Long recordId = args.getLong("recordId");
        return switch (action) {
            case "conclude" -> detectionService.conclude(recordId, uid).toJson().fluentPut("recordId", recordId);
            case "report" -> {
                AigcReportService.Report report = reportService.generate(recordId, uid);
                String fileName = report.reportNo() + ".pdf";
                context.addTrace(new JSONObject()
                        .fluentPut("type", "file")
                        .fluentPut("deskToolName", "生成文件：" + fileName)
                        .fluentPut("toolName", "aigc_verdict")
                        .fluentPut("fileName", fileName)
                        .fluentPut("format", "pdf")
                        .fluentPut("size", report.bytes())
                        .fluentPut("url", report.url()));
                context.emitTeam(new JSONObject()
                        .fluentPut("kind", "file")
                        .fluentPut("fileName", fileName)
                        .fluentPut("format", "pdf")
                        .fluentPut("size", report.bytes())
                        .fluentPut("url", report.url()));
                yield new JSONObject().fluentPut("recordId", recordId).fluentPut("reportNo", report.reportNo())
                        .fluentPut("pages", report.pages()).fluentPut("url", report.url())
                        .fluentPut("how", "把下载链接以 Markdown 链接形式告诉用户。");
            }
            case "review" -> detectionService.recordJson(detectionService.review(recordId, uid, args.getString("label"),
                    args.getString("generator"), args.getString("note")));
            default -> throw new IllegalArgumentException("action 只能是 conclude / report / review");
        };
    }

    // ------------------------------------------------------------------ helpers

    private static JSONObject abbreviateEvidence(JSONObject view) {
        JSONArray findings = view.getJSONArray("findings");
        if (findings != null) {
            for (int i = 0; i < findings.size(); i++) {
                JSONObject f = findings.getJSONObject(i);
                if (f.get("evidence") != null) {
                    f.put("evidence", StringUtils.abbreviate(JSON.toJSONString(f.get("evidence")), EVIDENCE_CHARS));
                }
            }
        }
        return view;
    }

    private static String action(JSONObject args) {
        return StringUtils.lowerCase(StringUtils.defaultString(args.getString("action")), Locale.ROOT);
    }

    /** One tool of the group; failures come back as text the model can act on. */
    private static class AigcTool implements ToolCallback {
        private final String name;
        private final String label;
        private final String description;
        private final String schema;
        private final ChatToolContext context;
        private final BiFunction<String, JSONObject, Object> handler;

        AigcTool(String name, String label, String description, String schema, ChatToolContext context,
                BiFunction<String, JSONObject, Object> handler) {
            this.name = name;
            this.label = label;
            this.description = description;
            this.schema = schema;
            this.context = context;
            this.handler = handler;
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return ToolDefinition.builder().name(name).description(description).inputSchema(schema).build();
        }

        @Override
        public String call(String toolInput) {
            long start = System.currentTimeMillis();
            JSONObject args;
            try {
                args = StringUtils.isBlank(toolInput) ? new JSONObject() : JSON.parseObject(toolInput);
            } catch (Exception e) {
                return "调用失败：参数不是合法的 JSON。";
            }
            if (args == null) {
                args = new JSONObject();
            }
            String uid = context.getUserId();
            String action = StringUtils.defaultIfBlank(args.getString("action"), args.getString("dimension"));
            String result;
            boolean ok = false;
            try {
                result = JSON.toJSONString(handler.apply(uid, args));
                ok = true;
            } catch (IllegalArgumentException e) {
                result = "操作未执行：" + e.getMessage();
            } catch (RuntimeException e) {
                log.warn("AIGC tool failed, tool={}, action={}, uid={}, errorType={}, msg={}", name, action, uid,
                        e.getClass().getSimpleName(), e.getMessage(), e);
                result = "操作失败：" + StringUtils.defaultIfBlank(e.getMessage(), e.getClass().getSimpleName());
            }
            if (result.length() > MAX_RESULT_CHARS) {
                result = result.substring(0, MAX_RESULT_CHARS) + "…（已截断）";
            }
            log.info("AIGC tool called, tool={}, action={}, uid={}, ok={}, resultChars={}, costMs={}", name, action, uid, ok,
                    result.length(), System.currentTimeMillis() - start);
            context.addTrace(new JSONObject()
                    .fluentPut("type", "link")
                    .fluentPut("deskToolName", label + "：" + action)
                    .fluentPut("toolName", name)
                    .fluentPut("arguments", args)
                    .fluentPut("content", StringUtils.abbreviate(result, 2000)));
            return result;
        }
    }

    /** Detection appends findings and may run alongside other dimensions of the same file. */
    private static final class ParallelAigcTool extends AigcTool implements ParallelToolCalls.ParallelSafe {
        ParallelAigcTool(String name, String label, String description, String schema, ChatToolContext context,
                BiFunction<String, JSONObject, Object> handler) {
            super(name, label, description, schema, context, handler);
        }
    }
}

package com.iflytek.astron.console.hub.service.aigc.detector;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.service.aigc.Aigc;
import com.iflytek.astron.console.hub.service.aigc.AigcDetector;
import com.iflytek.astron.console.hub.service.aigc.AigcProperties;
import com.iflytek.astron.console.hub.service.aigc.DetectorResult;
import com.iflytek.astron.console.hub.service.aigc.ExternalTools;
import com.iflytek.astron.console.hub.service.aigc.MediaFile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 读标识, local part: the C2PA manifest (read and validated with the official c2patool), the GB
 * 45438-2025 implicit label, IPTC / EXIF / generator metadata, and a SynthID note. SynthID is a
 * pixel watermark that only Google can read (synthid.com, no public API here), so it is reported as
 * not connected, with a manual check suggested when the file looks Google-made.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProvenanceMarkDetector implements AigcDetector {

    static final String C2PA = "c2pa";
    static final String GB45438 = "gb45438";
    static final String METADATA = "metadata";
    static final String SYNTHID = "synthid";

    private static final String C2PA_LABEL = "C2PA 内容凭证";
    private static final String GB_LABEL = "GB 45438 隐式标识";
    private static final String META_LABEL = "元数据与生成工具痕迹";
    private static final String SYNTHID_LABEL = "SynthID 水印";

    private final ExternalTools tools;
    private final AigcProperties props;

    @Override
    public List<String> dimensions() {
        return List.of(Aigc.MARK);
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public List<JSONObject> describe() {
        return List.of(
                item(C2PA, C2PA_LABEL, true, tools.hasC2patool() ? "c2patool 读取并校验签名" : "未安装 c2patool，只能判断是否存在清单"),
                item(GB45438, GB_LABEL, true, "本地解析 XMP / PNG 文本块 / MP4 元数据中的 AIGC 字段"),
                item(METADATA, META_LABEL, true, "IPTC DigitalSourceType、EXIF Software、SD / ComfyUI 参数等"),
                item(SYNTHID, SYNTHID_LABEL, false, "Google 未开放 SynthID 检测 API，疑似 Google 生成时提示到 synthid.com 人工复核"));
    }

    private static JSONObject item(String id, String label, boolean connected, String note) {
        return new JSONObject().fluentPut("detector", id)
                .fluentPut("label", label)
                .fluentPut("dimension", Aigc.MARK)
                .fluentPut("connected", connected)
                .fluentPut("note", note);
    }

    @Override
    public List<DetectorResult> detect(MediaFile media) {
        MetadataScanner.Scan scan;
        try {
            scan = MetadataScanner.scan(media.bytes(), media.ext(), media.info());
        } catch (RuntimeException e) {
            log.warn("Metadata scan failed, sha256={}, errorType={}", media.sha256(), e.getClass().getSimpleName());
            scan = new MetadataScanner.Scan(media.ext(), 0, null, null, List.of(), List.of(), List.of(), false, List.of());
        }
        List<DetectorResult> out = new ArrayList<>();
        C2paFacts c2pa = c2pa(media, scan.c2paPresent());
        out.add(c2pa.result());
        out.add(gb45438(scan));
        out.add(metadata(scan));
        out.add(synthId(scan, c2pa));
        return out;
    }

    // ------------------------------------------------------------------ C2PA

    private record C2paFacts(DetectorResult result, Set<String> generators) {}

    private C2paFacts c2pa(MediaFile media, boolean presentByScan) {
        if (!tools.hasC2patool()) {
            if (!presentByScan) {
                return new C2paFacts(DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.CLEAR, null,
                        "未发现 C2PA 内容凭证（未安装 c2patool，未做签名校验）。", new JSONObject().fluentPut("present", false)),
                        Set.of());
            }
            return new C2paFacts(DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.SUSPECT, null,
                    "文件含 C2PA 内容凭证，但服务器未安装 c2patool，无法读取声明和校验签名，需人工复核。",
                    new JSONObject().fluentPut("present", true)), Set.of());
        }
        Path tmp = null;
        try {
            tmp = ExternalTools.tempFile(media);
            ExternalTools.Result r = tools.run(List.of(props.getC2patoolPath(), tmp.toString()), 60);
            String version = tools.c2patoolVersion();
            if (!r.ok()) {
                String err = StringUtils.defaultString(r.stderr()) + StringUtils.defaultString(r.stdout());
                if (StringUtils.containsIgnoreCase(err, "No claim found") || StringUtils.containsIgnoreCase(err, "not found")) {
                    return new C2paFacts(DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.CLEAR, null,
                            "未发现 C2PA 内容凭证。", new JSONObject().fluentPut("present", false)).withVersion(version), Set.of());
                }
                if (StringUtils.containsIgnoreCase(err, "unsupported") || StringUtils.containsIgnoreCase(err, "UnsupportedType")) {
                    return new C2paFacts(DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, presentByScan ? Aigc.SUSPECT : Aigc.CLEAR,
                            null, "c2patool 不支持该格式" + (presentByScan ? "，但文件中有 C2PA 数据，需人工复核。" : "；未发现 C2PA 数据。"),
                            new JSONObject().fluentPut("present", presentByScan)).withVersion(version), Set.of());
                }
                if (presentByScan) {
                    return new C2paFacts(DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.SUSPECT, null,
                            "文件含 C2PA 数据但无法解析（可能已损坏或被篡改）：" + StringUtils.abbreviate(err.trim(), 200),
                            new JSONObject().fluentPut("present", true)).withVersion(version), Set.of());
                }
                return new C2paFacts(DetectorResult.error(C2PA, C2PA_LABEL, Aigc.MARK,
                        "c2patool 执行失败：" + StringUtils.abbreviate(err.trim(), 200)).withVersion(version), Set.of());
            }
            return interpret(JSON.parseObject(r.stdout()), version);
        } catch (IOException | RuntimeException e) {
            log.warn("C2PA read failed, sha256={}, errorType={}, msg={}", media.sha256(), e.getClass().getSimpleName(),
                    e.getMessage());
            return new C2paFacts(DetectorResult.error(C2PA, C2PA_LABEL, Aigc.MARK, "读取 C2PA 失败：" + e.getClass().getSimpleName()),
                    Set.of());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // temp file
                }
            }
        }
    }

    /** Turns c2patool's manifest store report into a finding. */
    static C2paFacts interpret(JSONObject store, String version) {
        String active = store.getString("active_manifest");
        JSONObject manifests = store.getJSONObject("manifests");
        String state = store.getString("validation_state");
        JSONObject manifest = manifests == null || active == null ? null : manifests.getJSONObject(active);
        Set<String> generators = new LinkedHashSet<>();
        Set<String> sourceTypes = new LinkedHashSet<>();
        Set<String> agents = new LinkedHashSet<>();
        List<String> actions = new ArrayList<>();
        if (manifests != null) {
            for (String key : manifests.keySet()) {
                JSONObject m = manifests.getJSONObject(key);
                collectGenerators(m, generators);
                JSONArray assertions = m.getJSONArray("assertions");
                if (assertions == null) {
                    continue;
                }
                for (int i = 0; i < assertions.size(); i++) {
                    JSONObject a = assertions.getJSONObject(i);
                    String label = StringUtils.defaultString(a.getString("label"));
                    if (!label.startsWith("c2pa.actions")) {
                        continue;
                    }
                    JSONArray list = a.getJSONObject("data") == null ? null : a.getJSONObject("data").getJSONArray("actions");
                    if (list == null) {
                        continue;
                    }
                    for (int j = 0; j < list.size(); j++) {
                        JSONObject act = list.getJSONObject(j);
                        String type = StringUtils.substringAfterLast(StringUtils.defaultString(act.getString("digitalSourceType")), "/");
                        if (StringUtils.isNotBlank(type)) {
                            sourceTypes.add(type);
                        }
                        Object agent = act.get("softwareAgent");
                        if (agent instanceof JSONObject ao && ao.getString("name") != null) {
                            agents.add(ao.getString("name"));
                        } else if (agent instanceof String s) {
                            agents.add(s);
                        }
                        if (key.equals(active) && actions.size() < 10) {
                            actions.add(act.getString("action") + (StringUtils.isBlank(type) ? "" : "(" + type + ")"));
                        }
                    }
                }
            }
        }
        JSONObject signature = manifest == null ? null : manifest.getJSONObject("signature_info");
        List<String> failures = new ArrayList<>();
        JSONObject results = store.getJSONObject("validation_results");
        JSONObject activeResults = results == null ? null : results.getJSONObject("activeManifest");
        JSONArray failureList = activeResults == null ? store.getJSONArray("validation_status") : activeResults.getJSONArray("failure");
        if (failureList != null) {
            for (int i = 0; i < failureList.size(); i++) {
                failures.add(failureList.getJSONObject(i).getString("code"));
            }
        }
        boolean tampered = "Invalid".equalsIgnoreCase(state)
                || failures.stream().anyMatch(c -> c != null && (c.contains("mismatch") || c.contains("Mismatch")));
        boolean trusted = "Trusted".equalsIgnoreCase(state);
        JSONObject evidence = new JSONObject()
                .fluentPut("present", true)
                .fluentPut("validationState", state)
                .fluentPut("trusted", trusted)
                .fluentPut("tampered", tampered)
                .fluentPut("failures", failures)
                .fluentPut("claimGenerators", generators)
                .fluentPut("softwareAgents", agents)
                .fluentPut("digitalSourceTypes", sourceTypes)
                .fluentPut("actions", actions)
                .fluentPut("signer", signature == null ? null
                        : StringUtils.defaultIfBlank(signature.getString("common_name"), signature.getString("issuer")))
                .fluentPut("issuer", signature == null ? null : signature.getString("issuer"))
                .fluentPut("signedAt", signature == null ? null : signature.getString("time"))
                .fluentPut("manifestCount", manifests == null ? 0 : manifests.size());
        boolean ai = sourceTypes.stream().anyMatch(MetadataScanner.AI_SOURCE_TYPES::contains);
        boolean partial = sourceTypes.stream().anyMatch(MetadataScanner.PARTIAL_SOURCE_TYPES::contains);
        boolean capture = sourceTypes.contains("digitalCapture");
        String who = generators.isEmpty() ? "" : "（生成方：" + String.join("、", generators) + "）";
        String sig = trusted ? "签名受信任" : tampered ? "签名校验失败，内容在签名后被改动" : "签名结构有效，签名证书不在信任列表";
        DetectorResult r;
        if (ai) {
            r = DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.HIT, 0.98,
                    "C2PA 内容凭证声明内容由 AI 生成（" + String.join("、", sourceTypes) + "）" + who + "；" + sig + "。", evidence);
        } else if (tampered) {
            r = DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.6,
                    "C2PA 内容凭证" + who + "校验失败，内容在签名后被改动（" + String.join("、", failures) + "）。", evidence);
        } else if (partial) {
            r = DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.6,
                    "C2PA 内容凭证声明内容含合成或 AI 增强成分（" + String.join("、", sourceTypes) + "）" + who + "；" + sig + "。", evidence);
        } else {
            evidence.put("captureClaim", capture);
            r = DetectorResult.of(C2PA, C2PA_LABEL, Aigc.MARK, Aigc.CLEAR, 0.02,
                    "C2PA 内容凭证未声明 AI 生成" + (capture ? "，声明为设备拍摄（digitalCapture）" : "") + who + "；" + sig + "。",
                    evidence);
        }
        return new C2paFacts(r.withVersion(version), generators);
    }

    private static void collectGenerators(JSONObject manifest, Set<String> out) {
        JSONArray info = manifest.getJSONArray("claim_generator_info");
        if (info != null) {
            for (int i = 0; i < info.size(); i++) {
                String name = info.getJSONObject(i).getString("name");
                if (StringUtils.isNotBlank(name)) {
                    out.add(name);
                }
            }
        }
        String legacy = manifest.getString("claim_generator");
        if (StringUtils.isNotBlank(legacy)) {
            out.add(StringUtils.substringBefore(legacy, " c2pa-rs"));
        }
    }

    // ------------------------------------------------------------------ GB 45438 / metadata / SynthID

    private DetectorResult gb45438(MetadataScanner.Scan scan) {
        JSONObject gb = scan.gb45438();
        if (gb == null) {
            return DetectorResult.of(GB45438, GB_LABEL, Aigc.MARK, Aigc.CLEAR, null,
                    "未发现 GB 45438 隐式标识（元数据可能已被转码或人为清除）。",
                    new JSONObject().fluentPut("container", scan.container()));
        }
        String label = StringUtils.trimToEmpty(gb.getString("Label"));
        JSONObject evidence = new JSONObject()
                .fluentPut("source", scan.gbSource())
                .fluentPut("container", scan.container())
                .fluentPut("fields", gb)
                .fluentPut("producer", MetadataScanner.decodeProducer(gb.getString("ContentProducer")))
                .fluentPut("propagator", MetadataScanner.decodeProducer(gb.getString("ContentPropagator")));
        String producer = StringUtils.defaultIfBlank(gb.getString("ContentProducer"), "未填写");
        return switch (label) {
            case "1" -> DetectorResult.of(GB45438, GB_LABEL, Aigc.MARK, Aigc.HIT, 0.99,
                    "文件带 GB 45438 隐式标识，Label=1（属于人工智能生成合成内容），生成服务提供者编码 " + producer + "。", evidence);
            case "2" -> DetectorResult.of(GB45438, GB_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.7,
                    "文件带 GB 45438 隐式标识，Label=2（传播平台标注：可能为 AI 生成合成内容）。", evidence);
            case "3" -> DetectorResult.of(GB45438, GB_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.6,
                    "文件带 GB 45438 隐式标识，Label=3（传播平台标注：疑似 AI 生成合成内容）。", evidence);
            default -> DetectorResult.of(GB45438, GB_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.5,
                    "文件带 AIGC 隐式标识字段，但 Label 取值不规范（" + label + "），需人工复核。", evidence);
        };
    }

    private DetectorResult metadata(MetadataScanner.Scan scan) {
        List<String> ai = scan.sourceTypes().stream().filter(MetadataScanner.AI_SOURCE_TYPES::contains).toList();
        List<String> partial = scan.sourceTypes().stream().filter(MetadataScanner.PARTIAL_SOURCE_TYPES::contains).toList();
        JSONObject evidence = new JSONObject()
                .fluentPut("container", scan.container())
                .fluentPut("segments", scan.segments())
                .fluentPut("digitalSourceTypes", scan.sourceTypes())
                .fluentPut("generationTraces", scan.strongTraces())
                .fluentPut("toolNames", scan.toolNames())
                .fluentPut("samples", scan.samples());
        if (!ai.isEmpty()) {
            return DetectorResult.of(METADATA, META_LABEL, Aigc.MARK, Aigc.HIT, 0.95,
                    "IPTC 元数据声明数字来源为 AI 生成（" + String.join("、", ai) + "）。", evidence);
        }
        if (!scan.strongTraces().isEmpty()) {
            return DetectorResult.of(METADATA, META_LABEL, Aigc.MARK, Aigc.HIT, 0.9,
                    "元数据中有生成工具写入的参数：" + String.join("、", scan.strongTraces()) + "。", evidence);
        }
        if (!partial.isEmpty() || !scan.toolNames().isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (!partial.isEmpty()) {
                parts.add("数字来源声明含合成 / AI 增强（" + String.join("、", partial) + "）");
            }
            if (!scan.toolNames().isEmpty()) {
                parts.add("出现 AI 工具名称：" + String.join("、", scan.toolNames()));
            }
            return DetectorResult.of(METADATA, META_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.55, String.join("；", parts) + "。", evidence);
        }
        return DetectorResult.of(METADATA, META_LABEL, Aigc.MARK, Aigc.CLEAR, null,
                "元数据中未发现 AI 生成声明或生成工具痕迹（" + scan.container() + "，" + scan.segments() + " 个元数据段）。", evidence);
    }

    private DetectorResult synthId(MetadataScanner.Scan scan, C2paFacts c2pa) {
        List<String> hints = new ArrayList<>();
        for (String g : c2pa.generators()) {
            String lower = g.toLowerCase(Locale.ROOT);
            if (lower.contains("google") || lower.contains("gemini") || lower.contains("imagen") || lower.contains("veo")) {
                hints.add("C2PA 生成方 " + g);
            }
        }
        for (String n : scan.toolNames()) {
            if (n.startsWith("Google")) {
                hints.add("元数据出现 " + n);
            }
        }
        if (scan.strongTraces().contains("Google AI 生成声明")) {
            hints.add("元数据含 Made with Google AI");
        }
        JSONObject evidence = new JSONObject().fluentPut("googleHints", hints).fluentPut("manualCheck", "https://synthid.com");
        if (!hints.isEmpty()) {
            return DetectorResult.of(SYNTHID, SYNTHID_LABEL, Aigc.MARK, Aigc.UNAVAILABLE, null,
                    "疑似 Google 生成（" + String.join("、", hints) + "），Google 产品会同时嵌入 SynthID 像素水印；本系统无法读取，建议到 synthid.com 人工复核。",
                    evidence);
        }
        return DetectorResult.of(SYNTHID, SYNTHID_LABEL, Aigc.MARK, Aigc.UNAVAILABLE, null,
                "SynthID 像素水印只能由 Google 检测（synthid.com），本系统未接入；未发现 Google 生成线索。", evidence);
    }
}

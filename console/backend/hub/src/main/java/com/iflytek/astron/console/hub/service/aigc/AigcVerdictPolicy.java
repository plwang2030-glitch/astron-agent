package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns detector findings into the three-level conclusion, deterministically, so the same evidence
 * always gives the same answer whoever asks (chat, API, report):
 * <ul>
 * <li><b>不可信</b>: at least one detector found positive evidence (an AI declaration in C2PA / GB
 * 45438 / IPTC, a generation trace, a high-risk face swap, or a model score above its high
 * threshold).</li>
 * <li><b>可信</b>: nothing suspicious and enough independent checks ran: a trusted C2PA capture
 * credential, or at least two clean generation checks, or one clean generation check plus a clean
 * (or not applicable) face-swap check. Without a trusted credential the confidence is at most
 * medium, because missing traces are not proof.</li>
 * <li><b>无法判定</b>: suspicious-only signals, conflicting results, or too few checks.</li>
 * </ul>
 */
public final class AigcVerdictPolicy {

    private AigcVerdictPolicy() {}

    public record Verdict(String verdict, String confidence, String lean, String headline, List<String> basis,
            List<String> conflicts, JSONObject coverage, List<String> limitations, List<String> advice) {

        public JSONObject toJson() {
            return new JSONObject()
                    .fluentPut("verdict", verdict)
                    .fluentPut("verdictLabel", Aigc.label(Aigc.VERDICT_LABELS, verdict))
                    .fluentPut("confidence", confidence)
                    .fluentPut("confidenceLabel", Aigc.label(Aigc.CONFIDENCE_LABELS, confidence))
                    .fluentPut("lean", lean)
                    .fluentPut("headline", headline)
                    .fluentPut("basis", basis)
                    .fluentPut("conflicts", conflicts)
                    .fluentPut("coverage", coverage)
                    .fluentPut("limitations", limitations)
                    .fluentPut("advice", advice);
        }
    }

    public static Verdict decide(List<DetectorResult> findings) {
        List<DetectorResult> hits = filter(findings, Aigc.HIT);
        List<DetectorResult> suspects = filter(findings, Aigc.SUSPECT);
        List<DetectorResult> clears = filter(findings, Aigc.CLEAR);
        JSONObject coverage = coverage(findings);
        List<String> limitations = limitations(findings);
        List<String> advice = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();

        if (!hits.isEmpty()) {
            Set<String> dims = dimensions(hits);
            boolean declared = hits.stream().anyMatch(h -> Aigc.MARK.equals(h.dimension()));
            String confidence = declared || dims.size() >= 2 || hits.size() >= 2 ? Aigc.HIGH : Aigc.MEDIUM;
            List<String> basis = new ArrayList<>();
            hits.forEach(h -> basis.add("【" + h.label() + "】" + h.summary()));
            suspects.forEach(s -> basis.add("【" + s.label() + "】（辅助）" + s.summary()));
            for (DetectorResult c : clears) {
                if (Aigc.GENERATION.equals(c.dimension()) || Aigc.FACE_SWAP.equals(c.dimension())) {
                    conflicts.add("【" + c.label() + "】" + c.summary());
                }
            }
            if (!conflicts.isEmpty()) {
                advice.add("部分检测项未检出，已按「任一项有确证即不可信」处理；如用于举证，建议结合原始来源人工复核。");
            }
            String what = declared ? "文件自带 AI 生成标识" : dims.contains(Aigc.FACE_SWAP) ? "检出 AI 换脸 / 人脸合成" : "检出 AI 生成痕迹";
            return new Verdict(Aigc.NOT_CREDIBLE, confidence, Aigc.NOT_CREDIBLE,
                    "不可信：" + what + "（" + hits.size() + " 项检出）。", basis, conflicts, coverage, limitations, advice);
        }

        if (!suspects.isEmpty()) {
            Set<String> dims = dimensions(suspects);
            List<String> basis = new ArrayList<>();
            suspects.forEach(s -> basis.add("【" + s.label() + "】" + s.summary()));
            clears.forEach(c -> conflicts.add("【" + c.label() + "】" + c.summary()));
            boolean leanFake = dims.size() >= 2;
            advice.add("存在可疑信号但没有确证，建议人工复核，或补充原始文件（未经平台转码的版本）后重新检测。");
            return new Verdict(Aigc.UNDETERMINED, Aigc.LOW, leanFake ? Aigc.NOT_CREDIBLE : null,
                    "无法判定：" + suspects.size() + " 项可疑" + (leanFake ? "（多个维度同时可疑，倾向不可信）" : "") + "，没有确证。",
                    basis, conflicts, coverage, limitations, advice);
        }

        DetectorResult trustedCapture = findings.stream()
                .filter(f -> "c2pa".equals(f.detector()) && Aigc.CLEAR.equals(f.status()) && f.evidence() != null
                        && f.evidence().getBooleanValue("trusted") && f.evidence().getBooleanValue("captureClaim"))
                .findFirst()
                .orElse(null);
        long cleanGeneration = clears.stream().filter(c -> Aigc.GENERATION.equals(c.dimension())).count();
        boolean faceOk = findings.stream()
                .anyMatch(f -> Aigc.FACE_SWAP.equals(f.dimension())
                        && (Aigc.CLEAR.equals(f.status()) || Aigc.NOT_APPLICABLE.equals(f.status())));
        List<String> basis = new ArrayList<>();
        clears.forEach(c -> basis.add("【" + c.label() + "】" + c.summary()));

        if (trustedCapture != null) {
            return new Verdict(Aigc.CREDIBLE, Aigc.HIGH, Aigc.CREDIBLE,
                    "可信：文件带受信任的 C2PA 拍摄凭证，且各项检测均未发现 AI 生成或换脸迹象。", basis, conflicts, coverage,
                    limitations, advice);
        }
        if (cleanGeneration >= 2 || (cleanGeneration >= 1 && faceOk)) {
            limitations.add("未检出不等于证明真实：文件没有可验证的来源凭证，结论基于检测模型未发现异常。");
            return new Verdict(Aigc.CREDIBLE, Aigc.MEDIUM, Aigc.CREDIBLE,
                    "可信：" + clears.size() + " 项检测均未发现 AI 生成、换脸或篡改迹象。", basis, conflicts, coverage,
                    limitations, advice);
        }
        advice.add("可用的检测项不足以下结论：请接入全生成检测模型（Skyra / DeCoF 或阿里云）和换脸甄别后重新检测。");
        return new Verdict(Aigc.UNDETERMINED, Aigc.LOW, null,
                "无法判定：未发现异常，但有效检测项不足（全生成检测 " + cleanGeneration + " 项）。", basis, conflicts, coverage,
                limitations, advice);
    }

    private static List<DetectorResult> filter(List<DetectorResult> findings, String status) {
        return findings.stream().filter(f -> status.equals(f.status())).toList();
    }

    private static Set<String> dimensions(List<DetectorResult> list) {
        Set<String> out = new LinkedHashSet<>();
        list.forEach(f -> out.add(f.dimension()));
        return out;
    }

    /** Per dimension: detectors that ran, did not apply, or were unavailable / failed. */
    static JSONObject coverage(List<DetectorResult> findings) {
        Map<String, JSONObject> byDim = new LinkedHashMap<>();
        for (String dim : List.of(Aigc.MARK, Aigc.FACE_SWAP, Aigc.GENERATION)) {
            byDim.put(dim, new JSONObject().fluentPut("label", Aigc.DIMENSION_LABELS.get(dim))
                    .fluentPut("ran", new JSONArray())
                    .fluentPut("notApplicable", new JSONArray())
                    .fluentPut("missing", new JSONArray()));
        }
        for (DetectorResult f : findings) {
            JSONObject d = byDim.get(f.dimension());
            if (d == null) {
                continue;
            }
            String key = f.ran() ? "ran" : Aigc.NOT_APPLICABLE.equals(f.status()) ? "notApplicable" : "missing";
            d.getJSONArray(key).add(f.label());
        }
        JSONObject out = new JSONObject();
        byDim.forEach(out::put);
        return out;
    }

    private static List<String> limitations(List<DetectorResult> findings) {
        List<String> out = new ArrayList<>();
        for (DetectorResult f : findings) {
            if (Aigc.ERROR.equals(f.status()) || Aigc.UNAVAILABLE.equals(f.status())) {
                out.add("【" + f.label() + "】" + StringUtils.defaultString(f.summary()));
            }
        }
        out.add("元数据标识会被平台转码、截图或人为清除，未发现标识不能证明内容真实。");
        return out;
    }
}

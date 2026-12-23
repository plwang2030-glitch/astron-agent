package com.iflytek.astron.console.hub.service.aigc;

import java.util.Map;

/** Vocabulary shared by detectors, the verdict policy, tools, the API and the report. */
public final class Aigc {

    private Aigc() {}

    // ---------------------------------------------------------------- dimensions
    /** 读标识: C2PA, GB 45438 implicit markers, IPTC / EXIF metadata, SynthID, Alibaba Cloud. */
    public static final String MARK = "MARK";
    /** 查换脸: Tencent Cloud DetectAIFakeFaces. */
    public static final String FACE_SWAP = "FACE_SWAP";
    /** 查全生成: self-hosted Skyra / DeCoF and Alibaba Cloud's AIGC classifier. */
    public static final String GENERATION = "GENERATION";

    // ---------------------------------------------------------------- finding status
    /** Positive evidence of AI generation or manipulation. */
    public static final String HIT = "HIT";
    /** Weak or partial evidence. */
    public static final String SUSPECT = "SUSPECT";
    /** The detector ran and found nothing. */
    public static final String CLEAR = "CLEAR";
    /** The check does not apply (e.g. no single clear face for face-swap detection). */
    public static final String NOT_APPLICABLE = "NOT_APPLICABLE";
    /** The detector is not connected (no credentials / endpoint) or the format is unsupported. */
    public static final String UNAVAILABLE = "UNAVAILABLE";
    public static final String ERROR = "ERROR";

    // ---------------------------------------------------------------- verdicts
    public static final String CREDIBLE = "CREDIBLE";
    public static final String NOT_CREDIBLE = "NOT_CREDIBLE";
    public static final String UNDETERMINED = "UNDETERMINED";

    public static final String HIGH = "HIGH";
    public static final String MEDIUM = "MEDIUM";
    public static final String LOW = "LOW";

    // ---------------------------------------------------------------- media
    public static final String IMAGE = "IMAGE";
    public static final String VIDEO = "VIDEO";

    public static final Map<String, String> DIMENSION_LABELS = Map.of(
            MARK, "读标识",
            FACE_SWAP, "查换脸",
            GENERATION, "查全生成");

    public static final Map<String, String> STATUS_LABELS = Map.of(
            HIT, "检出",
            SUSPECT, "可疑",
            CLEAR, "未检出",
            NOT_APPLICABLE, "不适用",
            UNAVAILABLE, "未接入",
            ERROR, "检测失败");

    public static final Map<String, String> VERDICT_LABELS = Map.of(
            CREDIBLE, "可信",
            NOT_CREDIBLE, "不可信",
            UNDETERMINED, "无法判定");

    public static final Map<String, String> CONFIDENCE_LABELS = Map.of(
            HIGH, "高",
            MEDIUM, "中",
            LOW, "低");

    public static String label(Map<String, String> labels, String key) {
        return key == null ? "" : labels.getOrDefault(key, key);
    }
}

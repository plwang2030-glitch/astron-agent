package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSONObject;

/**
 * What one detector concluded about one file.
 *
 * @param detector stable id, e.g. {@code c2pa}, {@code tencent_faceswap}, {@code model:skyra}
 * @param label human-readable detector name
 * @param status one of {@link Aigc#HIT} ... {@link Aigc#ERROR}
 * @param score probability of AI generation / manipulation (0-1), {@code null} when not scored
 * @param summary one or two sentences for the report
 * @param evidence raw facts behind the status (manifest fields, risk level, model output)
 */
public record DetectorResult(String detector, String label, String dimension, String status, Double score,
        String summary, JSONObject evidence, String version) {

    public static DetectorResult of(String detector, String label, String dimension, String status, Double score,
            String summary, JSONObject evidence) {
        return new DetectorResult(detector, label, dimension, status, score, summary,
                evidence == null ? new JSONObject() : evidence, null);
    }

    public static DetectorResult unavailable(String detector, String label, String dimension, String reason) {
        return of(detector, label, dimension, Aigc.UNAVAILABLE, null, reason, null);
    }

    public static DetectorResult error(String detector, String label, String dimension, String reason) {
        return of(detector, label, dimension, Aigc.ERROR, null, reason, null);
    }

    public DetectorResult withVersion(String v) {
        return new DetectorResult(detector, label, dimension, status, score, summary, evidence, v);
    }

    /** The detector produced a usable answer (HIT / SUSPECT / CLEAR). */
    public boolean ran() {
        return Aigc.HIT.equals(status) || Aigc.SUSPECT.equals(status) || Aigc.CLEAR.equals(status);
    }
}

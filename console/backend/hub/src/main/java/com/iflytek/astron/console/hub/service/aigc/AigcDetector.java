package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSONObject;

import java.util.List;

/**
 * One detection capability. Implementations never throw for detection problems: they report
 * {@link Aigc#UNAVAILABLE} or {@link Aigc#ERROR} so one failing service does not sink the check.
 */
public interface AigcDetector {

    /**
     * Dimensions this detector's findings belong to ({@link Aigc#MARK}, {@link Aigc#FACE_SWAP},
     * {@link Aigc#GENERATION}); one cloud call may answer several.
     */
    List<String> dimensions();

    /** Order within a dimension (lower runs first in listings). */
    default int order() {
        return 100;
    }

    /**
     * Which detectors this one provides and whether they are connected (for capabilities / prompts).
     */
    List<JSONObject> describe();

    List<DetectorResult> detect(MediaFile media);
}

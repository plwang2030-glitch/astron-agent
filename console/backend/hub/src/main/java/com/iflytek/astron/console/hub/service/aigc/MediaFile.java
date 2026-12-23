package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSONObject;

/**
 * A file under examination, read once and shared by all detectors.
 *
 * @param bytes full content
 * @param ext lower-case extension derived from the content (jpg, png, webp, mp4, mov, ...)
 * @param info ffprobe facts: width, height, durationSec, codec, formatName, tags
 */
public record MediaFile(String fileName, String mediaType, String mime, String ext, byte[] bytes, String sha256,
        JSONObject info) {

    public long size() {
        return bytes.length;
    }

    public boolean isImage() {
        return Aigc.IMAGE.equals(mediaType);
    }

    public boolean isVideo() {
        return Aigc.VIDEO.equals(mediaType);
    }

    /** Video duration in seconds, or {@code null} when unknown. */
    public Double durationSec() {
        return info == null ? null : info.getDouble("durationSec");
    }
}

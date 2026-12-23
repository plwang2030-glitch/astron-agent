package com.iflytek.astron.console.hub.service.aigc.detector;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.service.aigc.Aigc;
import com.iflytek.astron.console.hub.service.aigc.AigcDetector;
import com.iflytek.astron.console.hub.service.aigc.AigcProperties;
import com.iflytek.astron.console.hub.service.aigc.DetectorResult;
import com.iflytek.astron.console.hub.service.aigc.ExternalTools;
import com.iflytek.astron.console.hub.service.aigc.MediaFile;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.faceid.v20180301.FaceidClient;
import com.tencentcloudapi.faceid.v20180301.models.AttackRiskDetail;
import com.tencentcloudapi.faceid.v20180301.models.DetectAIFakeFacesRequest;
import com.tencentcloudapi.faceid.v20180301.models.DetectAIFakeFacesResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 查换脸: Tencent Cloud FaceID {@code DetectAIFakeFaces} through the official SDK. The API takes one
 * face per call: a JPG / PNG image or an MP4 / AVI / FLV / MOV video of at most 20 s, Base64 at
 * most 10 MB. Larger or other inputs are converted with ffmpeg first (image to JPEG, video to a
 * short 720p H.264 clip).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TencentFaceSwapDetector implements AigcDetector {

    static final String ID = "tencent_faceswap";
    private static final String LABEL = "腾讯云换脸甄别";
    /** Raw bytes such that Base64 stays below the 10 MB limit with margin. */
    private static final int MAX_RAW_BYTES = 7 * 1024 * 1024;
    private static final Set<String> IMAGE_EXT = Set.of("jpg", "png");
    private static final Set<String> VIDEO_EXT = Set.of("mp4", "avi", "flv", "mov");
    /** Risk detail types that point to recapture / watermarks rather than face synthesis. */
    private static final List<String> NON_SYNTHESIS_HINTS = List.of("watermark", "recapture", "remake", "screen");

    private final AigcProperties props;
    private final ExternalTools tools;

    @Override
    public List<String> dimensions() {
        return List.of(Aigc.FACE_SWAP);
    }

    @Override
    public List<JSONObject> describe() {
        boolean on = props.getTencent().configured();
        return List.of(new JSONObject().fluentPut("detector", ID)
                .fluentPut("label", LABEL)
                .fluentPut("dimension", Aigc.FACE_SWAP)
                .fluentPut("connected", on)
                .fluentPut("note", on ? "DetectAIFakeFaces，单人脸图片或 20 秒内视频" : "未配置 AIGC_TENCENT_SECRET_ID / SECRET_KEY"));
    }

    @Override
    public List<DetectorResult> detect(MediaFile media) {
        AigcProperties.Tencent cfg = props.getTencent();
        if (!cfg.configured()) {
            return List.of(DetectorResult.unavailable(ID, LABEL, Aigc.FACE_SWAP, "腾讯云换脸甄别未接入（未配置密钥）。"));
        }
        long start = System.currentTimeMillis();
        byte[] payload;
        long inputType;
        JSONObject prep = new JSONObject();
        try {
            if (media.isImage()) {
                inputType = 1;
                payload = IMAGE_EXT.contains(media.ext()) && media.size() <= MAX_RAW_BYTES ? media.bytes() : convertImage(media, prep);
            } else {
                inputType = 2;
                payload = prepareVideo(media, cfg, prep);
            }
        } catch (IOException e) {
            return List.of(DetectorResult.unavailable(ID, LABEL, Aigc.FACE_SWAP, "无法转换为换脸甄别接口支持的格式：" + e.getMessage()));
        }
        if (payload.length > MAX_RAW_BYTES) {
            return List.of(DetectorResult.unavailable(ID, LABEL, Aigc.FACE_SWAP, "文件压缩后仍超过接口 10MB 限制，未检测。"));
        }
        try {
            HttpProfile http = new HttpProfile();
            http.setEndpoint(cfg.getEndpoint());
            http.setReadTimeout(60);
            ClientProfile profile = new ClientProfile();
            profile.setHttpProfile(http);
            FaceidClient client = new FaceidClient(new Credential(cfg.getSecretId(), cfg.getSecretKey()),
                    StringUtils.defaultString(cfg.getRegion()), profile);
            DetectAIFakeFacesRequest req = new DetectAIFakeFacesRequest();
            req.setFaceInput(Base64.getEncoder().encodeToString(payload));
            req.setFaceInputType(inputType);
            DetectAIFakeFacesResponse resp = client.DetectAIFakeFaces(req);
            log.info("Tencent DetectAIFakeFaces done, sha256={}, type={}, level={}, requestId={}, costMs={}", media.sha256(),
                    inputType, resp.getAttackRiskLevel(), resp.getRequestId(), System.currentTimeMillis() - start);
            return List.of(interpret(resp, prep));
        } catch (TencentCloudSDKException e) {
            log.warn("Tencent DetectAIFakeFaces failed, sha256={}, code={}, requestId={}, msg={}", media.sha256(),
                    e.getErrorCode(), e.getRequestId(), e.getMessage());
            return List.of(mapError(e));
        } catch (RuntimeException e) {
            log.warn("Tencent DetectAIFakeFaces error, sha256={}, errorType={}, msg={}", media.sha256(),
                    e.getClass().getSimpleName(), e.getMessage());
            return List.of(DetectorResult.error(ID, LABEL, Aigc.FACE_SWAP, "调用腾讯云失败：" + e.getClass().getSimpleName()));
        }
    }

    private DetectorResult interpret(DetectAIFakeFacesResponse resp, JSONObject prep) {
        String level = StringUtils.defaultString(resp.getAttackRiskLevel());
        List<String> types = new ArrayList<>();
        if (resp.getAttackRiskDetailList() != null) {
            for (AttackRiskDetail d : resp.getAttackRiskDetailList()) {
                if (d != null && d.getType() != null) {
                    types.add(d.getType());
                }
            }
        }
        JSONObject evidence = new JSONObject()
                .fluentPut("attackRiskLevel", level)
                .fluentPut("attackRiskDetails", new JSONArray(types))
                .fluentPut("requestId", resp.getRequestId())
                .fluentPut("preprocess", prep);
        boolean onlyNonSynthesis = !types.isEmpty() && types.stream()
                .allMatch(t -> NON_SYNTHESIS_HINTS.stream()
                        .anyMatch(h -> t.toLowerCase(Locale.ROOT).contains(h)));
        String detail = types.isEmpty() ? "" : "（攻击痕迹：" + String.join("、", types) + "）";
        return switch (level) {
            case "High" -> onlyNonSynthesis
                    ? DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.SUSPECT, 0.6,
                            "人脸存在高风险攻击痕迹，但类型为翻拍 / 水印而非合成" + detail + "。", evidence)
                    : DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.HIT, 0.9,
                            "人脸高度疑似 AI 换脸或合成" + detail + "。", evidence);
            case "Mid" -> DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.SUSPECT, 0.55, "人脸中度疑似被攻击或合成" + detail + "。", evidence);
            case "Low" -> DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.CLEAR, 0.1, "未发现 AI 换脸或合成迹象（低风险）。", evidence);
            default -> DetectorResult.error(ID, LABEL, Aigc.FACE_SWAP, "接口返回未知风险等级：" + level);
        };
    }

    private DetectorResult mapError(TencentCloudSDKException e) {
        String code = StringUtils.defaultString(e.getErrorCode());
        JSONObject evidence = new JSONObject().fluentPut("errorCode", code).fluentPut("requestId", e.getRequestId());
        if (code.endsWith("IncompleteFace") || code.endsWith("CoveredFace") || code.endsWith("PoorImageQuality")) {
            return DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.NOT_APPLICABLE, null,
                    "未检测到完整、清晰的人脸（" + code + "），换脸检测不适用。", evidence);
        }
        if (code.startsWith("UnauthorizedOperation") || code.startsWith("AuthFailure")) {
            return DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.UNAVAILABLE, null,
                    "腾讯云换脸甄别不可用（" + code + "：服务未开通、欠费或密钥无效）。", evidence);
        }
        if (code.endsWith("ImageDecodeFailed") || code.endsWith("VideoDecodeFailed") || code.endsWith("VideoDurationExceeded")) {
            return DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.UNAVAILABLE, null, "接口无法处理该文件（" + code + "）。", evidence);
        }
        return DetectorResult.of(ID, LABEL, Aigc.FACE_SWAP, Aigc.ERROR, null,
                "腾讯云换脸甄别调用失败（" + code + "）：" + StringUtils.abbreviate(e.getMessage(), 160), evidence);
    }

    private byte[] convertImage(MediaFile media, JSONObject prep) throws IOException {
        if (!tools.hasFfmpeg()) {
            throw new IOException("服务器未安装 ffmpeg");
        }
        Path tmp = ExternalTools.tempFile(media);
        try {
            byte[] jpeg = tools.toJpeg(tmp, 1920);
            prep.fluentPut("converted", "jpg").fluentPut("bytes", jpeg.length);
            return jpeg;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private byte[] prepareVideo(MediaFile media, AigcProperties.Tencent cfg, JSONObject prep) throws IOException {
        Double duration = media.durationSec();
        boolean fits = VIDEO_EXT.contains(media.ext()) && media.size() <= MAX_RAW_BYTES && duration != null
                && duration <= 20;
        if (fits) {
            return media.bytes();
        }
        if (!tools.hasFfmpeg()) {
            throw new IOException("视频超过接口限制（20 秒 / 10MB）且服务器未安装 ffmpeg");
        }
        Path tmp = ExternalTools.tempFile(media);
        try {
            int seconds = Math.max(2, Math.min(cfg.getMaxVideoSeconds(), 20));
            byte[] clip = tools.clipVideo(tmp, seconds, 720, 28);
            if (clip.length > MAX_RAW_BYTES) {
                clip = tools.clipVideo(tmp, Math.min(seconds, 8), 480, 34);
            }
            prep.fluentPut("clippedSeconds", seconds).fluentPut("bytes", clip.length).fluentPut("note", "取视频开头片段送检");
            return clip;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}

package com.iflytek.astron.console.hub.service.aigc.detector;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.aliyun.green20220302.Client;
import com.aliyun.green20220302.models.DescribeUploadTokenResponse;
import com.aliyun.green20220302.models.DescribeUploadTokenResponseBody;
import com.aliyun.green20220302.models.ImageModerationRequest;
import com.aliyun.green20220302.models.ImageModerationResponse;
import com.aliyun.green20220302.models.VideoModerationRequest;
import com.aliyun.green20220302.models.VideoModerationResponse;
import com.aliyun.green20220302.models.VideoModerationResultRequest;
import com.aliyun.green20220302.models.VideoModerationResultResponse;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.teaopenapi.models.Config;
import com.aliyun.teautil.models.RuntimeOptions;
import com.iflytek.astron.console.hub.service.aigc.Aigc;
import com.iflytek.astron.console.hub.service.aigc.AigcDetector;
import com.iflytek.astron.console.hub.service.aigc.AigcProperties;
import com.iflytek.astron.console.hub.service.aigc.DetectorResult;
import com.iflytek.astron.console.hub.service.aigc.MediaFile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Alibaba Cloud Content Moderation Enhanced through the official SDK: {@code aigcDetectorFull} for
 * images (AI-generation classifier plus GB 45438 implicit label) and {@code videoAigcDetector} for
 * videos (asynchronous). Files go through the SDK's temporary upload (DescribeUploadToken + OSS),
 * so no public URL of our storage is needed. One call yields two findings: the implicit label (读标识)
 * and the classifier (查全生成).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AliyunAigcDetector implements AigcDetector {

    static final String MARK_ID = "aliyun_mark";
    static final String AIGC_ID = "aliyun_aigc";
    private static final String MARK_LABEL = "阿里云 AIGC 标识检测";
    private static final String AIGC_LABEL = "阿里云 AIGC 生成检测";
    private static final long IMAGE_LIMIT = 20L * 1024 * 1024;
    private static final Set<String> IMAGE_EXT = Set.of("jpg", "png", "bmp", "gif", "webp", "tif", "heic");

    private final AigcProperties props;

    @Override
    public List<String> dimensions() {
        return List.of(Aigc.MARK, Aigc.GENERATION);
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public List<JSONObject> describe() {
        boolean on = props.getAliyun().configured();
        String note = on ? "区域 " + props.getAliyun().getRegion() + "，图片 " + props.getAliyun().getImageService() + "，视频 "
                + props.getAliyun().getVideoService() : "未配置 AIGC_ALIYUN_ACCESS_KEY_ID / SECRET";
        return List.of(
                new JSONObject().fluentPut("detector", MARK_ID)
                        .fluentPut("label", MARK_LABEL)
                        .fluentPut("dimension", Aigc.MARK)
                        .fluentPut("connected", on)
                        .fluentPut("note", note),
                new JSONObject().fluentPut("detector", AIGC_ID)
                        .fluentPut("label", AIGC_LABEL)
                        .fluentPut("dimension", Aigc.GENERATION)
                        .fluentPut("connected", on)
                        .fluentPut("note", note));
    }

    @Override
    public List<DetectorResult> detect(MediaFile media) {
        AigcProperties.Aliyun cfg = props.getAliyun();
        if (!cfg.configured()) {
            String reason = "阿里云内容安全未接入（未配置 AccessKey）。";
            return List.of(DetectorResult.unavailable(MARK_ID, MARK_LABEL, Aigc.MARK, reason),
                    DetectorResult.unavailable(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, reason));
        }
        if (media.isImage() && (!IMAGE_EXT.contains(media.ext()) || media.size() > IMAGE_LIMIT)) {
            String reason = "阿里云图片检测只支持 20MB 以内的 PNG / JPG / BMP / GIF / WEBP 等格式。";
            return List.of(DetectorResult.unavailable(MARK_ID, MARK_LABEL, Aigc.MARK, reason),
                    DetectorResult.unavailable(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, reason));
        }
        long start = System.currentTimeMillis();
        try {
            Client client = client(cfg);
            String[] oss = upload(client, media);
            JSONObject params = new JSONObject()
                    .fluentPut("ossBucketName", oss[0])
                    .fluentPut("ossObjectName", oss[1])
                    .fluentPut("dataId", media.sha256().substring(0, 32));
            List<DetectorResult> out = media.isImage() ? image(client, cfg, params) : video(client, cfg, params);
            log.info("Aliyun AIGC detection done, sha256={}, media={}, statuses={}, costMs={}", media.sha256(),
                    media.mediaType(), out.stream().map(DetectorResult::status).toList(), System.currentTimeMillis() - start);
            return out;
        } catch (Exception e) {
            log.warn("Aliyun AIGC detection failed, sha256={}, errorType={}, msg={}", media.sha256(),
                    e.getClass().getSimpleName(), e.getMessage());
            String reason = "阿里云内容安全调用失败：" + StringUtils.abbreviate(StringUtils.defaultString(e.getMessage(),
                    e.getClass().getSimpleName()), 160);
            return List.of(DetectorResult.error(MARK_ID, MARK_LABEL, Aigc.MARK, reason),
                    DetectorResult.error(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, reason));
        }
    }

    private Client client(AigcProperties.Aliyun cfg) throws Exception {
        Config config = new Config()
                .setAccessKeyId(cfg.getAccessKeyId())
                .setAccessKeySecret(cfg.getAccessKeySecret())
                .setRegionId(cfg.getRegion())
                .setEndpoint(cfg.resolvedEndpoint())
                .setConnectTimeout(5000)
                .setReadTimeout(30000);
        return new Client(config);
    }

    /**
     * SDK temporary upload: returns {bucket, objectName}; the object is kept by Alibaba Cloud for 30
     * minutes.
     */
    private String[] upload(Client client, MediaFile media) throws Exception {
        DescribeUploadTokenResponse token = client.describeUploadToken();
        DescribeUploadTokenResponseBody.DescribeUploadTokenResponseBodyData data = token.getBody().getData();
        String endpoint = data.getOssInternetEndPoint();
        if (!StringUtils.startsWithIgnoreCase(endpoint, "http")) {
            endpoint = "https://" + endpoint;
        }
        OSS oss = new OSSClientBuilder().build(endpoint, data.getAccessKeyId(), data.getAccessKeySecret(), data.getSecurityToken());
        try {
            String objectName = data.getFileNamePrefix() + UUID.randomUUID() + "." + media.ext();
            oss.putObject(data.getBucketName(), objectName, new ByteArrayInputStream(media.bytes()));
            return new String[] {data.getBucketName(), objectName};
        } finally {
            oss.shutdown();
        }
    }

    private List<DetectorResult> image(Client client, AigcProperties.Aliyun cfg, JSONObject params) throws Exception {
        params.put("infoType", "aigcData");
        ImageModerationRequest req = new ImageModerationRequest()
                .setService(cfg.getImageService())
                .setServiceParameters(params.toJSONString());
        ImageModerationResponse resp = client.imageModerationWithOptions(req, new RuntimeOptions());
        JSONObject body = JSON.parseObject(JSON.toJSONString(resp.getBody().toMap()));
        Integer code = body.getInteger("Code");
        if (code == null || code != 200) {
            throw new IllegalStateException("Code=" + code + " Msg=" + body.getString("Msg"));
        }
        JSONObject dataObj = body.getJSONObject("Data");
        JSONObject ext = dataObj == null ? null : dataObj.getJSONObject("Ext");
        JSONObject aigc = ext == null || ext.getJSONObject("AigcData") == null ? null
                : ext.getJSONObject("AigcData").getJSONObject("AIGC");
        JSONArray labels = dataObj == null ? new JSONArray() : dataObj.getJSONArray("Result");
        String risk = dataObj == null ? null : dataObj.getString("RiskLevel");
        String requestId = body.getString("RequestId");
        return List.of(markResult(aigc, requestId), classifierResult(labels, risk, requestId, null));
    }

    private List<DetectorResult> video(Client client, AigcProperties.Aliyun cfg, JSONObject params) throws Exception {
        VideoModerationRequest req = new VideoModerationRequest()
                .setService(cfg.getVideoService())
                .setServiceParameters(params.toJSONString());
        VideoModerationResponse submit = client.videoModerationWithOptions(req, new RuntimeOptions());
        JSONObject submitBody = JSON.parseObject(JSON.toJSONString(submit.getBody().toMap()));
        if (submitBody.getInteger("Code") == null || submitBody.getInteger("Code") != 200) {
            throw new IllegalStateException("submit Code=" + submitBody.getInteger("Code") + " Msg=" + submitBody.getString("Message"));
        }
        String taskId = submitBody.getJSONObject("Data").getString("TaskId");
        long deadline = System.currentTimeMillis() + cfg.getVideoWaitSeconds() * 1000L;
        JSONObject body = null;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(Math.max(1, cfg.getVideoPollSeconds()) * 1000L);
            VideoModerationResultRequest q = new VideoModerationResultRequest()
                    .setService(cfg.getVideoService())
                    .setServiceParameters(new JSONObject().fluentPut("taskId", taskId).toJSONString());
            VideoModerationResultResponse r = client.videoModerationResultWithOptions(q, new RuntimeOptions());
            body = JSON.parseObject(JSON.toJSONString(r.getBody().toMap()));
            Integer code = body.getInteger("Code");
            if (code != null && code == 200) {
                break;
            }
            if (code == null || code != 280) {
                throw new IllegalStateException("result Code=" + code + " Msg=" + body.getString("Message"));
            }
            body = null;
        }
        if (body == null) {
            String reason = "阿里云视频检测在 " + cfg.getVideoWaitSeconds() + " 秒内未完成（任务 " + taskId + "），可稍后重新检测。";
            return List.of(DetectorResult.error(MARK_ID, MARK_LABEL, Aigc.MARK, reason),
                    DetectorResult.error(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, reason));
        }
        JSONObject data = body.getJSONObject("Data");
        JSONObject ext = data == null ? null : data.getJSONObject("Ext");
        JSONObject aigcData = ext == null ? null : ext.getJSONObject("AigcData");
        JSONObject aigc = aigcData == null ? null : aigcData.getJSONObject("AIGC");
        JSONObject frame = data == null ? null : data.getJSONObject("FrameResult");
        JSONArray summaries = frame == null ? new JSONArray() : frame.getJSONArray("FrameSummarys");
        JSONObject frameFacts = new JSONObject()
                .fluentPut("taskId", taskId)
                .fluentPut("frameNum", frame == null ? null : frame.getInteger("FrameNum"))
                .fluentPut("frameRiskLevel", frame == null ? null : frame.getString("RiskLevel"))
                .fluentPut("audioRiskLevel", data == null || data.getJSONObject("AudioResult") == null ? null
                        : data.getJSONObject("AudioResult").getString("RiskLevel"))
                .fluentPut("markResult", aigcData == null ? null : aigcData.getString("Result"));
        String risk = data == null ? null : data.getString("RiskLevel");
        return List.of(markResult(aigc, body.getString("RequestId")),
                classifierResult(summaries, risk, body.getString("RequestId"), frameFacts));
    }

    private DetectorResult markResult(JSONObject aigc, String requestId) {
        JSONObject evidence = new JSONObject().fluentPut("requestId", requestId).fluentPut("aigc", aigc);
        if (aigc == null || StringUtils.isBlank(aigc.getString("Label"))) {
            return DetectorResult.of(MARK_ID, MARK_LABEL, Aigc.MARK, Aigc.CLEAR, null, "阿里云未检出 AIGC 隐式标识。", evidence);
        }
        String label = aigc.getString("Label").trim();
        String producer = StringUtils.defaultIfBlank(aigc.getString("ContentProducer"), "未填写");
        if ("1".equals(label)) {
            return DetectorResult.of(MARK_ID, MARK_LABEL, Aigc.MARK, Aigc.HIT, 0.99,
                    "阿里云检出 AIGC 隐式标识 Label=1（AI 生成合成），生成服务提供者编码 " + producer + "。", evidence);
        }
        return DetectorResult.of(MARK_ID, MARK_LABEL, Aigc.MARK, Aigc.SUSPECT, 0.6,
                "阿里云检出 AIGC 隐式标识 Label=" + label + "（传播平台标注可能 / 疑似 AI 生成）。", evidence);
    }

    /**
     * Labels: image {@code Result[{Label, Confidence}]}, video {@code FrameSummarys[{Label,
     * LabelSum}]}.
     */
    private DetectorResult classifierResult(JSONArray labels, String riskLevel, String requestId, JSONObject extra) {
        List<String> hits = new ArrayList<>();
        Double best = null;
        if (labels != null) {
            for (int i = 0; i < labels.size(); i++) {
                JSONObject l = labels.getJSONObject(i);
                String name = l.getString("Label");
                if (name == null || name.startsWith("nonLabel")) {
                    continue;
                }
                Double conf = l.getDouble("Confidence");
                Integer sum = l.getInteger("LabelSum");
                hits.add(name + (conf != null ? "(" + conf + ")" : sum != null ? "×" + sum : ""));
                if (conf != null && (best == null || conf > best)) {
                    best = conf;
                }
            }
        }
        JSONObject evidence = new JSONObject().fluentPut("requestId", requestId)
                .fluentPut("riskLevel", riskLevel)
                .fluentPut("labels", hits);
        if (extra != null) {
            evidence.putAll(extra);
        }
        Double score = best == null ? null : best / 100.0;
        String risk = StringUtils.lowerCase(StringUtils.defaultString(riskLevel), Locale.ROOT);
        String what = hits.isEmpty() ? "" : "（标签 " + String.join("、", hits) + "）";
        return switch (risk) {
            case "high" -> DetectorResult.of(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, Aigc.HIT, score == null ? 0.9 : score,
                    "阿里云判定高风险：内容很可能由 AI 生成" + what + "。", evidence);
            case "medium" -> DetectorResult.of(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, Aigc.SUSPECT, score == null ? 0.6 : score,
                    "阿里云判定中风险：疑似 AI 生成，建议人工复核" + what + "。", evidence);
            case "low", "none" -> DetectorResult.of(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, Aigc.CLEAR, score == null ? 0.05 : score,
                    "阿里云未发现明显 AI 生成迹象（风险等级 " + risk + "）" + what + "。", evidence);
            default -> hits.isEmpty()
                    ? DetectorResult.of(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, Aigc.CLEAR, 0.05, "阿里云未返回 AIGC 标签。", evidence)
                    : DetectorResult.of(AIGC_ID, AIGC_LABEL, Aigc.GENERATION, Aigc.SUSPECT, score, "阿里云返回 AIGC 标签" + what + "。", evidence);
        };
    }
}

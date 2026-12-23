package com.iflytek.astron.console.hub.service.aigc.detector;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.service.aigc.Aigc;
import com.iflytek.astron.console.hub.service.aigc.AigcDetector;
import com.iflytek.astron.console.hub.service.aigc.AigcProperties;
import com.iflytek.astron.console.hub.service.aigc.DetectorResult;
import com.iflytek.astron.console.hub.service.aigc.MediaFile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 查全生成: self-hosted open-source detectors such as Skyra (artifact-grounded MLLM) and DeCoF (frame
 * consistency), one finding per configured model. Each model runs behind a small inference service
 * with this contract:
 *
 * <pre>
 * POST {endpoint}   multipart/form-data: file, mediaType (IMAGE|VIDEO), sha256, fileName
 * Authorization: Bearer {apiKey}   (when configured)
 * 200 {"score":0.93,"label":"fake","explanation":"...","artifacts":[{"type":"...","time":"00:03"}],"modelVersion":"..."}
 * </pre>
 *
 * {@code score} is the probability that the content is AI generated. Updating a model with samples
 * from newly released video generators only changes the service behind the endpoint.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModelEndpointDetector implements AigcDetector {

    private final AigcProperties props;

    @Override
    public List<String> dimensions() {
        return List.of(Aigc.GENERATION);
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public List<JSONObject> describe() {
        List<JSONObject> out = new ArrayList<>();
        for (AigcProperties.Model m : props.getModels()) {
            out.add(new JSONObject().fluentPut("detector", id(m))
                    .fluentPut("label", label(m))
                    .fluentPut("dimension", Aigc.GENERATION)
                    .fluentPut("connected", m.configured())
                    .fluentPut("mediaTypes", m.getMediaTypes())
                    .fluentPut("note", m.configured() ? "自部署推理服务" : "未配置推理服务地址"));
        }
        return out;
    }

    @Override
    public List<DetectorResult> detect(MediaFile media) {
        List<DetectorResult> out = new ArrayList<>();
        for (AigcProperties.Model m : props.getModels()) {
            if (StringUtils.isBlank(m.getName())) {
                continue;
            }
            if (!supports(m, media)) {
                out.add(DetectorResult.of(id(m), label(m), Aigc.GENERATION, Aigc.NOT_APPLICABLE, null,
                        label(m) + " 只用于" + mediaNames(m) + "。", null));
                continue;
            }
            if (!m.configured()) {
                out.add(DetectorResult.unavailable(id(m), label(m), Aigc.GENERATION, label(m) + " 推理服务未部署。"));
                continue;
            }
            out.add(call(m, media));
        }
        return out;
    }

    private DetectorResult call(AigcProperties.Model m, MediaFile media) {
        long start = System.currentTimeMillis();
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(10))
                .readTimeout(Duration.ofSeconds(Math.max(5, m.getTimeoutSeconds())))
                .callTimeout(Duration.ofSeconds(Math.max(5, m.getTimeoutSeconds()) + 10))
                .build();
        RequestBody body = new MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", "media." + media.ext(), RequestBody.create(media.bytes(), MediaType.parse(media.mime())))
                .addFormDataPart("mediaType", media.mediaType())
                .addFormDataPart("sha256", media.sha256())
                .addFormDataPart("fileName", StringUtils.defaultString(media.fileName()))
                .build();
        Request.Builder req = new Request.Builder().url(m.getEndpoint()).post(body);
        if (StringUtils.isNotBlank(m.getApiKey())) {
            req.header("Authorization", "Bearer " + m.getApiKey());
        }
        try (Response resp = client.newCall(req.build()).execute()) {
            ResponseBody rb = resp.body();
            String text = rb == null ? "" : rb.string();
            if (!resp.isSuccessful()) {
                log.warn("Model detector HTTP error, model={}, status={}, sha256={}", m.getName(), resp.code(), media.sha256());
                return DetectorResult.error(id(m), label(m), Aigc.GENERATION,
                        label(m) + " 返回 HTTP " + resp.code() + "：" + StringUtils.abbreviate(text, 160));
            }
            JSONObject json = JSON.parseObject(text);
            Double score = json.getDouble("score");
            log.info("Model detector done, model={}, sha256={}, score={}, costMs={}", m.getName(), media.sha256(), score,
                    System.currentTimeMillis() - start);
            if (score == null || score < 0 || score > 1) {
                return DetectorResult.error(id(m), label(m), Aigc.GENERATION, label(m) + " 未返回 0-1 之间的 score。");
            }
            return interpret(m, json, score);
        } catch (Exception e) {
            log.warn("Model detector failed, model={}, sha256={}, errorType={}, msg={}", m.getName(), media.sha256(),
                    e.getClass().getSimpleName(), e.getMessage());
            return DetectorResult.error(id(m), label(m), Aigc.GENERATION, label(m) + " 调用失败：" + e.getClass().getSimpleName());
        }
    }

    static DetectorResult interpret(AigcProperties.Model m, JSONObject json, double score) {
        JSONObject evidence = new JSONObject()
                .fluentPut("score", score)
                .fluentPut("label", json.getString("label"))
                .fluentPut("explanation", StringUtils.abbreviate(json.getString("explanation"), 2000))
                .fluentPut("artifacts", json.get("artifacts"))
                .fluentPut("highThreshold", m.getHighThreshold())
                .fluentPut("lowThreshold", m.getLowThreshold());
        String pct = String.format(Locale.ROOT, "%.0f%%", score * 100);
        String why = StringUtils.isBlank(json.getString("explanation")) ? ""
                : "；模型说明：" + StringUtils.abbreviate(json.getString("explanation"), 200);
        DetectorResult r;
        if (score >= m.getHighThreshold()) {
            r = DetectorResult.of(id(m), label(m), Aigc.GENERATION, Aigc.HIT, score,
                    label(m) + " 判定为 AI 生成，置信度 " + pct + why + "。", evidence);
        } else if (score <= m.getLowThreshold()) {
            r = DetectorResult.of(id(m), label(m), Aigc.GENERATION, Aigc.CLEAR, score,
                    label(m) + " 未发现生成痕迹，AI 生成概率 " + pct + why + "。", evidence);
        } else {
            r = DetectorResult.of(id(m), label(m), Aigc.GENERATION, Aigc.SUSPECT, score,
                    label(m) + " 结果处于不确定区间，AI 生成概率 " + pct + why + "。", evidence);
        }
        return r.withVersion(StringUtils.left(json.getString("modelVersion"), 64));
    }

    private static boolean supports(AigcProperties.Model m, MediaFile media) {
        return m.getMediaTypes() == null || m.getMediaTypes().isEmpty()
                || m.getMediaTypes().stream().anyMatch(t -> t.equalsIgnoreCase(media.mediaType()));
    }

    private static String mediaNames(AigcProperties.Model m) {
        return String.join(" / ", m.getMediaTypes()
                .stream()
                .map(t -> Aigc.VIDEO.equalsIgnoreCase(t) ? "视频" : Aigc.IMAGE.equalsIgnoreCase(t) ? "图片" : t)
                .toList());
    }

    static String id(AigcProperties.Model m) {
        return "model:" + m.getName();
    }

    private static String label(AigcProperties.Model m) {
        return StringUtils.defaultIfBlank(m.getLabel(), m.getName());
    }
}

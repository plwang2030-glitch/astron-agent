package com.iflytek.astron.console.hub.service.aigc;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings of the AIGC detection gateway ({@code astron.aigc.*}). Cloud credentials come from
 * environment variables (see application.yml); a detector without credentials or endpoint reports
 * itself as not connected instead of failing the check.
 */
@Data
@Component
@ConfigurationProperties(prefix = "astron.aigc")
public class AigcProperties {

    /** Largest file accepted for a check. */
    private long maxFileBytes = 100L * 1024 * 1024;
    /** Download timeout for files given by URL. */
    private int downloadTimeoutSeconds = 60;
    /** Allow http(s) URLs that resolve to private / loopback addresses (local testing only). */
    private boolean allowPrivateUrls = false;
    /** Free checks per user per day in chat (0 = unlimited). */
    private int freeDailyQuota = 5;
    /** Users without the daily chat limit (e.g. law-firm or audit accounts). */
    private List<String> unlimitedUids = new ArrayList<>();
    /** Worker threads for detectors and batch tasks. */
    private int workerThreads = 8;
    /** Most items in one batch task. */
    private int maxBatchItems = 100;

    /** Official C2PA command-line tool (Content Authenticity Initiative); blank = not used. */
    private String c2patoolPath = "c2patool";
    private String ffmpegPath = "ffmpeg";
    private String ffprobePath = "ffprobe";

    private Aliyun aliyun = new Aliyun();
    private Tencent tencent = new Tencent();
    /** Self-hosted open-source generation detectors (Skyra, DeCoF, ...). */
    private List<Model> models = defaultModels();
    private Report report = new Report();
    private Callback callback = new Callback();

    /** Alibaba Cloud Content Moderation Enhanced: AIGC detection with GB 45438 implicit markers. */
    @Data
    public static class Aliyun {
        private boolean enabled = true;
        private String accessKeyId;
        private String accessKeySecret;
        /** aigcDetectorFull / videoAigcDetector are offered in cn-shanghai and cn-beijing only. */
        private String region = "cn-shanghai";
        private String endpoint;
        private String imageService = "aigcDetectorFull";
        private String videoService = "videoAigcDetector";
        /** How long to wait for an asynchronous video result. */
        private int videoWaitSeconds = 90;
        private int videoPollSeconds = 5;

        public boolean configured() {
            return enabled && notBlank(accessKeyId) && notBlank(accessKeySecret);
        }

        public String resolvedEndpoint() {
            return notBlank(endpoint) ? endpoint : "green-cip." + region + ".aliyuncs.com";
        }
    }

    /** Tencent Cloud FaceID DetectAIFakeFaces (换脸甄别 / AI 人脸防护盾). */
    @Data
    public static class Tencent {
        private boolean enabled = true;
        private String secretId;
        private String secretKey;
        private String region = "";
        private String endpoint = "faceid.tencentcloudapi.com";
        /** Videos longer than this are cut before upload (the API accepts at most 20 s). */
        private int maxVideoSeconds = 15;

        public boolean configured() {
            return enabled && notBlank(secretId) && notBlank(secretKey);
        }
    }

    /**
     * A self-hosted detector service. Contract: {@code POST endpoint} multipart with {@code file},
     * {@code mediaType}, {@code sha256}; response JSON {@code {"score":0..1,"label":"fake|real",
     * "explanation":"...","artifacts":[...],"modelVersion":"..."}} where score is the probability of AI
     * generation.
     */
    @Data
    public static class Model {
        private String name;
        private String label;
        private String endpoint;
        private String apiKey;
        /** IMAGE and / or VIDEO. */
        private List<String> mediaTypes = new ArrayList<>(List.of("VIDEO"));
        private int timeoutSeconds = 60;
        /** score at or above: AI generated. */
        private double highThreshold = 0.85;
        /** score at or below: no generation trace. */
        private double lowThreshold = 0.2;

        public boolean configured() {
            return notBlank(endpoint);
        }
    }

    @Data
    public static class Report {
        /** CJK TrueType font (.ttf / .ttc); blank = search common system locations. */
        private String fontPath;
        /** Shown on the report as the issuing organisation. */
        private String issuer = "AIGC 内容检测中心";
        /** Print the signature / seal block for an appraisal institution. */
        private boolean signatureBlock = true;
    }

    @Data
    public static class Callback {
        private int timeoutSeconds = 10;
        private int maxAttempts = 3;
        /** Allow callbacks to private addresses (local testing only). */
        private boolean allowPrivate = false;
    }

    private static List<Model> defaultModels() {
        Model skyra = new Model();
        skyra.setName("skyra");
        skyra.setLabel("Skyra（视频伪迹推理 MLLM）");
        Model decof = new Model();
        decof.setName("decof");
        decof.setLabel("DeCoF（帧一致性检测）");
        return new ArrayList<>(List.of(skyra, decof));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}

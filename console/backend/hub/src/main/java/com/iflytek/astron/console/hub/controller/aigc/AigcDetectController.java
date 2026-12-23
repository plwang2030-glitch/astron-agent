package com.iflytek.astron.console.hub.controller.aigc;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.commons.response.ApiResult;
import com.iflytek.astron.console.commons.util.RequestContextUtil;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionRecord;
import com.iflytek.astron.console.hub.service.aigc.AigcApiKeyService;
import com.iflytek.astron.console.hub.service.aigc.AigcDetectionService;
import com.iflytek.astron.console.hub.service.aigc.AigcQuotaService;
import com.iflytek.astron.console.hub.service.aigc.AigcReportService;
import com.iflytek.astron.console.hub.service.aigc.AigcTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;

/**
 * Console side of the AIGC detection gateway for signed-in users: single checks, the batch backend,
 * records and reports, human review (the sample library) and API keys for server-to-server access.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "AIGC detection (console)")
@RequestMapping("/aigc-detect")
public class AigcDetectController {

    private final AigcDetectionService detectionService;
    private final AigcReportService reportService;
    private final AigcTaskService taskService;
    private final AigcQuotaService quotaService;
    private final AigcApiKeyService apiKeyService;

    @GetMapping("/capabilities")
    @Operation(summary = "Detectors and whether each is connected")
    public ApiResult<JSONArray> capabilities() {
        return ApiResult.success(detectionService.capabilities());
    }

    @GetMapping("/quota")
    @Operation(summary = "Today's free checks of the signed-in user")
    public ApiResult<JSONObject> quota() {
        AigcQuotaService.Usage u = quotaService.chatUsage(RequestContextUtil.getUID());
        return ApiResult.success(new JSONObject().fluentPut("used", u.used())
                .fluentPut("limit", u.limit())
                .fluentPut("remaining", u.remaining())
                .fluentPut("unlimited", u.unlimited()));
    }

    @PostMapping("/detect")
    @Operation(summary = "Check one file by URL (all dimensions, three-level verdict)")
    public ApiResult<JSONObject> detect(@RequestBody DetectForm form) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> withReport(detectionService.detectAll(source(uid).url(form.getUrl())
                .fileName(form.getFileName())
                .build()), uid, form.isReport()));
    }

    @PostMapping(value = "/detect/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check one uploaded file (all dimensions, three-level verdict)")
    public ApiResult<JSONObject> upload(@RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "false") boolean report) throws IOException {
        String uid = RequestContextUtil.getUID();
        byte[] bytes = file.getBytes();
        return guarded(() -> withReport(detectionService.detectAll(source(uid).bytes(bytes)
                .fileName(file.getOriginalFilename())
                .build()), uid, report));
    }

    @GetMapping("/records")
    @Operation(summary = "Recent records of the signed-in user")
    public ApiResult<JSONArray> records(@RequestParam(defaultValue = "20") int limit) {
        String uid = RequestContextUtil.getUID();
        JSONArray out = new JSONArray();
        detectionService.list(uid, limit).forEach(r -> out.add(detectionService.recordJson(r)));
        return ApiResult.success(out);
    }

    @GetMapping("/records/{id}")
    @Operation(summary = "One record with every finding and the verdict")
    public ApiResult<JSONObject> record(@PathVariable Long id) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> detectionService.view(id, uid, true));
    }

    @PostMapping("/records/{id}/report")
    @Operation(summary = "Generate the PDF report")
    public ApiResult<JSONObject> report(@PathVariable Long id) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> {
            AigcReportService.Report r = reportService.generate(id, uid);
            return new JSONObject().fluentPut("reportNo", r.reportNo()).fluentPut("url", r.url()).fluentPut("pages", r.pages());
        });
    }

    @PostMapping("/records/{id}/review")
    @Operation(summary = "Human review result (labelled sample)")
    public ApiResult<JSONObject> review(@PathVariable Long id, @RequestBody ReviewForm form) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> detectionService.recordJson(detectionService.review(id, uid, form.getLabel(),
                form.getGenerator(), form.getNote())));
    }

    @GetMapping(value = "/samples/export", produces = "text/csv")
    @Operation(summary = "Reviewed samples as CSV, for retraining the generation detectors")
    public ResponseEntity<byte[]> exportSamples(@RequestParam(defaultValue = "1000") int limit) {
        String uid = RequestContextUtil.getUID();
        StringBuilder csv = new StringBuilder("\uFEFFrecordId,sha256,mediaType,reviewLabel,generator,verdict,evidenceUrl,reviewTime,note\r\n");
        for (AigcDetectionRecord r : detectionService.reviewedSamples(uid, limit)) {
            csv.append(r.getId())
                    .append(',')
                    .append(cell(r.getSha256()))
                    .append(',')
                    .append(cell(r.getMediaType()))
                    .append(',')
                    .append(cell(r.getReviewLabel()))
                    .append(',')
                    .append(cell(r.getReviewGenerator()))
                    .append(',')
                    .append(cell(r.getVerdict()))
                    .append(',')
                    .append(cell(detectionService.evidenceUrl(r)))
                    .append(',')
                    .append(cell(r.getReviewTime() == null ? null : r.getReviewTime().toString()))
                    .append(',')
                    .append(cell(r.getReviewNote()))
                    .append("\r\n");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=aigc-samples.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ batch backend

    @PostMapping("/tasks")
    @Operation(summary = "Submit a batch of URLs (results via GET /tasks/{taskId})")
    public ApiResult<JSONObject> submit(@RequestBody TaskForm form) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> taskService.submit(uid, null, form.items(), null));
    }

    @GetMapping("/tasks")
    public ApiResult<JSONArray> tasks(@RequestParam(defaultValue = "20") int limit) {
        return ApiResult.success(taskService.list(RequestContextUtil.getUID(), limit));
    }

    @GetMapping("/tasks/{taskId}")
    public ApiResult<JSONObject> task(@PathVariable String taskId) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> taskService.view(uid, taskId));
    }

    // ------------------------------------------------------------------ API keys

    @PostMapping("/api-keys")
    @Operation(summary = "Create an API key for the open API (shown once)")
    public ApiResult<JSONObject> createKey(@RequestBody KeyForm form) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> apiKeyService.create(uid, form.getName(), form.getDailyQuota()));
    }

    @GetMapping("/api-keys")
    public ApiResult<List<JSONObject>> keys() {
        return ApiResult.success(apiKeyService.list(RequestContextUtil.getUID()));
    }

    @PostMapping("/api-keys/{id}/revoke")
    public ApiResult<Boolean> revoke(@PathVariable Long id) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> {
            apiKeyService.revoke(uid, id);
            return true;
        });
    }

    // ------------------------------------------------------------------ helpers

    private AigcDetectionService.Source.SourceBuilder source(String uid) {
        return AigcDetectionService.Source.builder()
                .uid(uid)
                .channel(AigcDetectionRecord.CHANNEL_CONSOLE)
                .quotaOwner("chat:" + uid)
                .quotaLimit(quotaService.chatLimit(uid));
    }

    private JSONObject withReport(JSONObject view, String uid, boolean report) {
        if (report) {
            AigcReportService.Report r = reportService.generate(view.getLong("recordId"), uid);
            view.put("reportUrl", r.url());
            view.put("reportNo", r.reportNo());
        }
        return view;
    }

    private static String cell(String v) {
        String s = StringUtils.defaultString(v);
        return s.matches(".*[\",\\r\\n].*") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    static <T> ApiResult<T> guarded(Supplier<T> action) {
        try {
            return ApiResult.success(action.get());
        } catch (IllegalArgumentException e) {
            return ApiResult.error(-1, e.getMessage());
        } catch (IllegalStateException e) {
            log.warn("AIGC request failed, msg={}", e.getMessage());
            return ApiResult.error(-1, e.getMessage());
        }
    }

    @Data
    public static class DetectForm {
        private String url;
        private String fileName;
        private String dataId;
        private boolean report;
    }

    @Data
    public static class ReviewForm {
        private String label;
        private String generator;
        private String note;
    }

    @Data
    public static class KeyForm {
        private String name;
        private Integer dailyQuota;
    }

    @Data
    public static class TaskForm {
        private List<DetectForm> items;
        private String callbackUrl;

        List<AigcTaskService.Item> items() {
            return items == null ? List.of()
                    : items.stream()
                            .map(i -> new AigcTaskService.Item(i.getUrl(), i.getDataId(), i.getFileName()))
                            .toList();
        }
    }
}

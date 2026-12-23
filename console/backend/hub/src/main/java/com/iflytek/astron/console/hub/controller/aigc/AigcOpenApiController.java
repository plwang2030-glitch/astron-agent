package com.iflytek.astron.console.hub.controller.aigc;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.commons.response.ApiResult;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionRecord;
import com.iflytek.astron.console.hub.service.aigc.AigcApiKeyService;
import com.iflytek.astron.console.hub.service.aigc.AigcDetectionService;
import com.iflytek.astron.console.hub.service.aigc.AigcQuotaService;
import com.iflytek.astron.console.hub.service.aigc.AigcReportService;
import com.iflytek.astron.console.hub.service.aigc.AigcTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

/**
 * Open API of the AIGC detection gateway for audit teams (审核团队：一个 API + 批量 + 回调). Authenticated
 * with an API key ({@code Authorization: Bearer aigc_...}); results are scoped to the key's owner
 * and counted against the key's daily quota.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "AIGC detection (open API)")
@RequestMapping("/open-api/aigc/v1")
public class AigcOpenApiController {

    private final AigcDetectionService detectionService;
    private final AigcReportService reportService;
    private final AigcTaskService taskService;
    private final AigcQuotaService quotaService;

    @GetMapping("/capabilities")
    public ApiResult<JSONArray> capabilities() {
        return ApiResult.success(detectionService.capabilities());
    }

    @GetMapping("/quota")
    public ApiResult<JSONObject> quota(@AuthenticationPrincipal AigcApiKeyService.Principal key) {
        AigcQuotaService.Usage u = quotaService.apiUsage(key.keyId(), key.dailyQuota());
        return ApiResult.success(new JSONObject().fluentPut("used", u.used())
                .fluentPut("limit", u.limit())
                .fluentPut("remaining", u.remaining())
                .fluentPut("unlimited", u.unlimited()));
    }

    @PostMapping("/detect")
    @Operation(summary = "Synchronous check of one file URL")
    public ApiResult<JSONObject> detect(@AuthenticationPrincipal AigcApiKeyService.Principal key,
            @RequestBody AigcDetectController.DetectForm form) {
        return AigcDetectController.guarded(() -> withReport(detectionService.detectAll(source(key)
                .url(form.getUrl())
                .fileName(form.getFileName())
                .dataId(form.getDataId())
                .build()), key, form.isReport()));
    }

    @PostMapping(value = "/detect/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Synchronous check of one uploaded file")
    public ApiResult<JSONObject> upload(@AuthenticationPrincipal AigcApiKeyService.Principal key,
            @RequestPart("file") MultipartFile file, @RequestParam(required = false) String dataId,
            @RequestParam(defaultValue = "false") boolean report) throws IOException {
        byte[] bytes = file.getBytes();
        return AigcDetectController.guarded(() -> withReport(detectionService.detectAll(source(key).bytes(bytes)
                .fileName(file.getOriginalFilename())
                .dataId(dataId)
                .build()), key, report));
    }

    @PostMapping("/tasks")
    @Operation(summary = "Asynchronous batch of URLs with an optional signed callback")
    public ApiResult<JSONObject> submit(@AuthenticationPrincipal AigcApiKeyService.Principal key,
            @RequestBody AigcDetectController.TaskForm form) {
        return AigcDetectController.guarded(() -> taskService.submit(key.uid(), key.keyId(), form.items(), form.getCallbackUrl()));
    }

    @GetMapping("/tasks/{taskId}")
    public ApiResult<JSONObject> task(@AuthenticationPrincipal AigcApiKeyService.Principal key, @PathVariable String taskId) {
        return AigcDetectController.guarded(() -> taskService.view(key.uid(), taskId));
    }

    @GetMapping("/records/{id}")
    public ApiResult<JSONObject> record(@AuthenticationPrincipal AigcApiKeyService.Principal key, @PathVariable Long id) {
        return AigcDetectController.guarded(() -> detectionService.view(id, key.uid(), true));
    }

    @PostMapping("/records/{id}/report")
    public ApiResult<JSONObject> report(@AuthenticationPrincipal AigcApiKeyService.Principal key, @PathVariable Long id) {
        return AigcDetectController.guarded(() -> {
            AigcReportService.Report r = reportService.generate(id, key.uid());
            return new JSONObject().fluentPut("reportNo", r.reportNo()).fluentPut("url", r.url()).fluentPut("pages", r.pages());
        });
    }

    private AigcDetectionService.Source.SourceBuilder source(AigcApiKeyService.Principal key) {
        return AigcDetectionService.Source.builder()
                .uid(key.uid())
                .channel(AigcDetectionRecord.CHANNEL_API)
                .apiKeyId(key.keyId())
                .quotaOwner("api:" + key.keyId())
                .quotaLimit(key.dailyQuota());
    }

    private JSONObject withReport(JSONObject view, AigcApiKeyService.Principal key, boolean report) {
        if (report) {
            AigcReportService.Report r = reportService.generate(view.getLong("recordId"), key.uid());
            view.put("reportUrl", r.url());
            view.put("reportNo", r.reportNo());
        }
        return view;
    }
}

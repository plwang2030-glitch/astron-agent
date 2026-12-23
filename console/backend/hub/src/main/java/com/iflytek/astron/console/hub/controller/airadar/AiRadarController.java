package com.iflytek.astron.console.hub.controller.airadar;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.commons.response.ApiResult;
import com.iflytek.astron.console.commons.util.RequestContextUtil;
import com.iflytek.astron.console.hub.service.airadar.RadarBriefingService;
import com.iflytek.astron.console.hub.service.airadar.RadarCollector;
import com.iflytek.astron.console.hub.service.airadar.RadarNotebookService;
import com.iflytek.astron.console.hub.service.airadar.RadarSubscriptionService;
import com.iflytek.astron.console.hub.service.airadar.SourceCatalog;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.Supplier;

/** AI radar for the signed-in user: sources, briefings, notebook and settings. */
@RestController
@RequiredArgsConstructor
@Tag(name = "AI radar")
@RequestMapping("/ai-radar")
public class AiRadarController {

    private final RadarCollector collector;
    private final RadarBriefingService briefings;
    private final RadarNotebookService notebook;
    private final RadarSubscriptionService subscriptions;

    @GetMapping("/sources")
    @Operation(summary = "Source catalog with each source's last collection status")
    public ApiResult<JSONObject> sources() {
        String uid = RequestContextUtil.getUID();
        return ApiResult.success(new JSONObject().fluentPut("sources", collector.health(subscriptions.customSources(uid)))
                .fluentPut("webSearchOnly", SourceCatalog.WEB_SEARCH_ONLY)
                .fluentPut("lastRun", collector.lastRun() == null ? null : collector.lastRun().toString()));
    }

    @PostMapping("/collect")
    @Operation(summary = "Collect all sources now")
    public ApiResult<JSONObject> collect() {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> collector.collect(null, subscriptions.customSources(uid), uid));
    }

    @GetMapping("/briefings")
    public ApiResult<JSONArray> briefings(@RequestParam(required = false) String type,
            @RequestParam(defaultValue = "14") int limit) {
        String uid = RequestContextUtil.getUID();
        JSONArray out = new JSONArray();
        briefings.history(uid, type, limit).forEach(b -> out.add(RadarBriefingService.json(b, false)));
        return ApiResult.success(out);
    }

    @GetMapping("/briefings/{id}")
    public ApiResult<JSONObject> briefing(@PathVariable Long id) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> RadarBriefingService.json(briefings.owned(uid, id), true));
    }

    @PostMapping("/briefings/run")
    @Operation(summary = "Write a briefing now in the background (DAILY / WEEKLY)")
    public ApiResult<JSONObject> run(@RequestBody RunForm form) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> RadarBriefingService.json(briefings.start(uid, form.getType(), "MANUAL"), false));
    }

    @GetMapping("/notes/week")
    public ApiResult<JSONObject> week(@RequestParam(required = false) String week) {
        return ApiResult.success(notebook.week(RequestContextUtil.getUID(), week));
    }

    @GetMapping("/settings")
    public ApiResult<JSONObject> settings() {
        return ApiResult.success(RadarSubscriptionService.json(subscriptions.find(RequestContextUtil.getUID())));
    }

    @PostMapping("/settings")
    public ApiResult<JSONObject> updateSettings(@RequestBody SettingsForm form) {
        String uid = RequestContextUtil.getUID();
        return guarded(() -> RadarSubscriptionService.json(subscriptions.update(uid, null, new RadarSubscriptionService.Settings(
                form.getDaily(), form.getWeekly(), form.getProfile(), form.getFocus(), form.getBotId()))));
    }

    private static <T> ApiResult<T> guarded(Supplier<T> action) {
        try {
            return ApiResult.success(action.get());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ApiResult.error(-1, e.getMessage());
        }
    }

    @Data
    public static class RunForm {
        private String type;
    }

    @Data
    public static class SettingsForm {
        private Boolean daily;
        private Boolean weekly;
        private String profile;
        private String focus;
        private Integer botId;
    }
}

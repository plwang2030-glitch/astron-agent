package com.iflytek.astron.console.hub.service.chat.springai;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.service.ManagedWebSearchService;
import com.iflytek.astron.console.hub.service.ManagedWebSearchService.SearchAugmentation;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.nio.charset.StandardCharsets;

/**
 * Spring AI tool wrapping the managed web search (Spark X1 deep web search). Returns the
 * summarized, citation-tagged answer as the tool result and records the search trace into
 * {@link ChatToolContext}.
 */
@Slf4j
public class WebSearchToolCallback implements ToolCallback {

    private static final String INPUT_SCHEMA = """
            {"type":"object","properties":{"query":{"type":"string",\
            "description":"A precise web search query based on the user's request."}},"required":["query"]}""";

    private final ManagedWebSearchService managedWebSearchService;
    private final ChatToolContext context;

    public WebSearchToolCallback(ManagedWebSearchService managedWebSearchService, ChatToolContext context) {
        this.managedWebSearchService = managedWebSearchService;
        this.context = context;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return ToolDefinition.builder()
                .name("web_search")
                .description("Search the live web for up-to-date external information (recent events, prices, "
                        + "policies, schedules, releases, rankings, status).")
                .inputSchema(INPUT_SCHEMA)
                .build();
    }

    @Override
    public String call(String toolInput) {
        String query = null;
        if (StringUtils.isNotBlank(toolInput)) {
            try {
                JSONObject args = JSON.parseObject(toolInput);
                if (args != null) {
                    query = args.getString("query");
                }
            } catch (Exception e) {
                log.warn(
                        "Failed to parse web_search tool input as JSON, inputBytes={}, errorType={}",
                        toolInput.getBytes(StandardCharsets.UTF_8).length,
                        e.getClass().getSimpleName());
            }
        }
        if (StringUtils.isBlank(query)) {
            return "No query provided.";
        }
        if (!context.claimCollaborationWebSearch()) {
            return "The collaboration research budget is exhausted. Do not call web_search again; summarize the "
                    + "evidence already collected and state the remaining uncertainty.";
        }
        log.info(
                "web_search tool invoked, userId={}, queryBytes={}",
                context.getUserId(),
                query.getBytes(StandardCharsets.UTF_8).length);

        SearchAugmentation result = managedWebSearchService.search(query, context.getUserId());
        if (result.failed()) {
            // Spell out "do not retry": with a bare failure the model searched again with another query,
            // and every extra round is another full model call before the user sees anything.
            return "Web search is unavailable right now. Do not call web_search again in this turn; answer from "
                    + "your own knowledge and briefly tell the user the answer could not be checked online.";
        }
        JSONArray toolCalls;
        try {
            toolCalls = JSON.parseArray(StringUtils.defaultIfBlank(result.traceJson(), "[]"));
        } catch (Exception e) {
            log.warn("Failed to parse web search trace JSON, skipping trace");
            toolCalls = null;
        }
        if (toolCalls != null) {
            for (int i = 0; i < toolCalls.size(); i++) {
                JSONObject trace = toolCalls.getJSONObject(i);
                if (trace != null) {
                    trace.put("success", true);
                    context.addTrace(trace);
                }
            }
        }
        return StringUtils.defaultIfBlank(result.summary(), "No results.");
    }
}

package com.iflytek.astron.console.hub.service.chat.springai;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.service.ManagedWebSearchService;
import com.iflytek.astron.console.hub.service.aigc.AigcToolFactory;
import com.iflytek.astron.console.hub.service.airadar.RadarToolFactory;
import com.iflytek.astron.console.hub.service.ashare.AShareToolFactory;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentToolFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Resolves the Spring AI tool callbacks for a standalone agent. {@code web_search} and
 * {@code current_time} are built-in tools that are ALWAYS available (matching the legacy default
 * behavior where OpenAI-compatible providers always exposed them, regardless of the bot's
 * {@code openedTool}); MCP tools are added from the bot's configured MCP server URLs. All providers
 * use the managed web_search tool (decision C).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentToolCallbackResolver {

    private final ManagedWebSearchService managedWebSearchService;
    private final McpToolCallbackFactory mcpToolCallbackFactory;
    private final SkillToolCallbackFactory skillToolCallbackFactory;
    private final LinkToolCallbackFactory linkToolCallbackFactory;
    private final WorkflowToolCallbackFactory workflowToolCallbackFactory;
    /** Optional so that tests can build the resolver without the built-in domain services. */
    private AShareToolFactory aShareToolFactory;
    /** Optional for the same reason: AIGC detection (aigc_detect group). */
    private AigcToolFactory aigcToolFactory;
    /** Optional for the same reason: AI information radar (ai_radar group). */
    private RadarToolFactory radarToolFactory;
    /** Optional so Personal Agent tests can construct this resolver without persistence services. */
    private PersonalAgentToolFactory personalAgentToolFactory;

    @Autowired(required = false)
    public void setAShareToolFactory(AShareToolFactory aShareToolFactory) {
        this.aShareToolFactory = aShareToolFactory;
    }

    @Autowired(required = false)
    public void setAigcToolFactory(AigcToolFactory aigcToolFactory) {
        this.aigcToolFactory = aigcToolFactory;
    }

    @Autowired(required = false)
    public void setRadarToolFactory(RadarToolFactory radarToolFactory) {
        this.radarToolFactory = radarToolFactory;
    }

    @Autowired(required = false)
    public void setPersonalAgentToolFactory(PersonalAgentToolFactory personalAgentToolFactory) {
        this.personalAgentToolFactory = personalAgentToolFactory;
    }

    /**
     * @param openedTool retained for future per-tool gating; built-in tools are always included.
     * @param skills enriched skill entries; each yields read_skill_/run_skill_ tool callbacks.
     * @param tools saved tool-square plugins JSON ({@code [{"toolId":"tool@xxx",...}]}); each yields a
     *        Link tool callback executed through the core-link runtime.
     * @param workflows saved workflows JSON ({@code [{"flowId":"xxx",...}]}); each yields a workflow
     *        tool callback executed through the core workflow engine.
     */
    public List<ToolCallback> resolve(String openedTool, String mcpServerUrls, List<JSONObject> skills,
            String tools, String workflows, ChatToolContext context) throws IOException {
        return resolve(openedTool, mcpServerUrls, skills, tools, workflows, context, true);
    }

    /**
     * @param includeBuiltins {@code false} skips the always-on web_search / current_time tools (used by
     *        callers that supply their own tool set, such as the agent builder).
     */
    public List<ToolCallback> resolve(String openedTool, String mcpServerUrls, List<JSONObject> skills,
            String tools, String workflows, ChatToolContext context, boolean includeBuiltins) throws IOException {
        return resolve(openedTool, mcpServerUrls, skills, tools, workflows, context, includeBuiltins, null);
    }

    /**
     * @param builtinTools opt-in built-in tool groups of the agent ({@code a_share}: A-share market
     *        data, paper trading, trading lessons and strategy evolution)
     */
    public List<ToolCallback> resolve(String openedTool, String mcpServerUrls, List<JSONObject> skills,
            String tools, String workflows, ChatToolContext context, boolean includeBuiltins,
            List<String> builtinTools) throws IOException {
        List<ToolCallback> callbacks = new ArrayList<>();
        if (hasAShare(builtinTools)) {
            callbacks.addAll(aShareToolFactory.create(context));
        }
        if (hasAigc(builtinTools)) {
            callbacks.addAll(aigcToolFactory.create(context));
        }
        if (hasRadar(builtinTools)) {
            callbacks.addAll(radarToolFactory.create(context));
        }
        if (hasPersonalAgent(builtinTools)) {
            callbacks.addAll(personalAgentToolFactory.create(context));
        }
        if (includeBuiltins) {
            callbacks.add(new WebSearchToolCallback(managedWebSearchService, context));
            callbacks.add(new CurrentTimeToolCallback());
        }
        callbacks.addAll(mcpToolCallbackFactory.build(parseMcpUrls(mcpServerUrls), context));
        callbacks.addAll(skillToolCallbackFactory.build(skills));
        callbacks.addAll(linkToolCallbackFactory.build(parseToolIds(tools), context));
        callbacks.addAll(workflowToolCallbackFactory.build(parseFlowIds(workflows), context));
        return callbacks;
    }

    /**
     * Prompt section for the agent's opt-in tool groups (the A-share trading memory); empty for none.
     */
    public String builtinContextPrompt(List<String> builtinTools, String userId) {
        if (StringUtils.isBlank(userId)) {
            return "";
        }
        StringBuilder prompt = new StringBuilder();
        if (hasAShare(builtinTools)) {
            prompt.append(StringUtils.defaultString(aShareToolFactory.contextPrompt(userId)));
        }
        if (hasAigc(builtinTools)) {
            try {
                prompt.append(StringUtils.defaultString(aigcToolFactory.contextPrompt(userId)));
            } catch (RuntimeException e) {
                log.warn("AIGC context prompt skipped, errorType={}, msg={}", e.getClass().getSimpleName(), e.getMessage());
            }
        }
        if (hasRadar(builtinTools)) {
            try {
                prompt.append(StringUtils.defaultString(radarToolFactory.contextPrompt(userId)));
            } catch (RuntimeException e) {
                log.warn("AI radar context prompt skipped, errorType={}, msg={}", e.getClass().getSimpleName(), e.getMessage());
            }
        }
        return prompt.toString();
    }

    private boolean hasAShare(List<String> builtinTools) {
        return aShareToolFactory != null && builtinTools != null && builtinTools.contains(AShareToolFactory.GROUP);
    }

    private boolean hasAigc(List<String> builtinTools) {
        return aigcToolFactory != null && builtinTools != null && builtinTools.contains(AigcToolFactory.GROUP);
    }

    private boolean hasRadar(List<String> builtinTools) {
        return radarToolFactory != null && builtinTools != null && builtinTools.contains(RadarToolFactory.GROUP);
    }

    private boolean hasPersonalAgent(List<String> builtinTools) {
        return personalAgentToolFactory != null
                && builtinTools != null
                && builtinTools.contains(PersonalAgentToolFactory.GROUP);
    }

    /** Parses the saved {@code builtin_tools} JSON array; tolerant of malformed input. */
    public static List<String> parseBuiltinTools(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            return JSON.parseArray(json.trim(), String.class)
                    .stream()
                    .filter(StringUtils::isNotBlank)
                    .map(String::trim)
                    .distinct()
                    .toList();
        } catch (Exception e) {
            log.warn("Invalid builtin_tools json, bodyBytes={}", json.getBytes(StandardCharsets.UTF_8).length);
            return List.of();
        }
    }

    /**
     * Extract the {@code toolId} list from the saved plugin tools JSON; tolerant of malformed input.
     */
    private List<String> parseToolIds(String tools) {
        if (StringUtils.isBlank(tools)) {
            return List.of();
        }
        List<String> toolIds = new ArrayList<>();
        try {
            JSONArray array = JSON.parseArray(tools.trim());
            for (int i = 0; i < array.size(); i++) {
                JSONObject item = array.getJSONObject(i);
                if (item == null) {
                    continue;
                }
                String toolId = item.getString("toolId");
                if (StringUtils.isNotBlank(toolId)) {
                    toolIds.add(toolId.trim());
                }
            }
        } catch (Exception e) {
            log.warn(
                    "Invalid bot tools json, bodyBytes={}, errorType={}",
                    tools.getBytes(StandardCharsets.UTF_8).length,
                    e.getClass().getSimpleName());
            return List.of();
        }
        return toolIds.stream().distinct().toList();
    }

    /** Extract the {@code flowId} list from the saved workflows JSON; tolerant of malformed input. */
    private List<String> parseFlowIds(String workflows) {
        if (StringUtils.isBlank(workflows)) {
            return List.of();
        }
        List<String> flowIds = new ArrayList<>();
        try {
            JSONArray array = JSON.parseArray(workflows.trim());
            for (int i = 0; i < array.size(); i++) {
                JSONObject item = array.getJSONObject(i);
                if (item == null) {
                    continue;
                }
                String flowId = item.getString("flowId");
                if (StringUtils.isNotBlank(flowId)) {
                    flowIds.add(flowId.trim());
                }
            }
        } catch (Exception e) {
            log.warn(
                    "Invalid bot workflows json, bodyBytes={}, errorType={}",
                    workflows.getBytes(StandardCharsets.UTF_8).length,
                    e.getClass().getSimpleName());
            return List.of();
        }
        return flowIds.stream().distinct().toList();
    }

    private List<String> parseMcpUrls(String mcpServerUrls) {
        if (StringUtils.isBlank(mcpServerUrls)) {
            return List.of();
        }
        String trimmed = mcpServerUrls.trim();
        if (trimmed.startsWith("[")) {
            return JSON.parseArray(trimmed, String.class)
                    .stream()
                    .filter(StringUtils::isNotBlank)
                    .map(String::trim)
                    .distinct()
                    .toList();
        }
        return Arrays.stream(trimmed.split(","))
                .map(String::trim)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .toList();
    }
}

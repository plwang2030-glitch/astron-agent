package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.iflytek.astron.console.hub.entity.airadar.RadarBriefing;
import com.iflytek.astron.console.hub.entity.airadar.RadarItem;
import com.iflytek.astron.console.hub.entity.airadar.RadarNote;
import com.iflytek.astron.console.hub.entity.airadar.RadarSubscription;
import com.iflytek.astron.console.hub.service.chat.springai.ChatToolContext;
import com.iflytek.astron.console.hub.service.chat.springai.ParallelToolCalls;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * Opt-in tool group {@code ai_radar}: the information radar of an AI blogger. {@code ai_radar_feed}
 * reads the collected sources and the originals behind them, {@code ai_radar_filings} searches
 * company disclosures, {@code ai_radar_note} is the notebook (first-hand notes, one-line clues,
 * topic library) and {@code ai_radar_brief} stores the daily / weekly briefings and the user's
 * settings.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RadarToolFactory {

    public static final String GROUP = "ai_radar";
    private static final int MAX_RESULT_CHARS = 14_000;

    private final RadarCollector collector;
    private final ArticleReader reader;
    private final FilingService filingService;
    private final RadarNotebookService notebook;
    private final RadarBriefingService briefings;
    private final RadarSubscriptionService subscriptions;

    public List<ToolCallback> create(ChatToolContext context) {
        Consumer<ChatToolContext> remember = c -> subscriptions.ensure(c.getUserId(), c.getBotId());
        return List.of(
                new ParallelTool("ai_radar_feed", "AI 情报信源", FEED_DESC, FEED_SCHEMA, context, this::feed, remember),
                new ParallelTool("ai_radar_filings", "上市公司披露", FILINGS_DESC, FILINGS_SCHEMA, context, this::filings, remember),
                new RadarTool("ai_radar_note", "选题与一手素材", NOTE_DESC, NOTE_SCHEMA, context, this::note, remember),
                new RadarTool("ai_radar_brief", "AI 日报", BRIEF_DESC, BRIEF_SCHEMA, context,
                        (uid, args) -> brief(uid, args, context), remember));
    }

    /** Per-user facts for the system prompt. */
    public String contextPrompt(String uid) {
        LocalDate today = RadarNotebookService.today();
        StringBuilder sb = new StringBuilder("\n\n## AI 情报环境（系统注入）\n");
        sb.append("- 今天：")
                .append(today)
                .append("（")
                .append(today.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.CHINA))
                .append("），本周 ")
                .append(RadarNotebookService.weekKey(today))
                .append('\n');
        LocalDateTime last = collector.lastRun();
        sb.append("- 信源最近一次采集：")
                .append(last == null ? "本次服务启动后还没有采集（需要时调用 ai_radar_feed 的 collect）"
                        : last.toString().replace('T', ' ').substring(0, 16))
                .append('\n');
        sb.append("- 过去 24 小时新条目：").append(collector.counts(uid, 24)).append('\n');
        RadarBriefing todayBrief = briefings.latest(uid, Radar.DAILY, today);
        sb.append("- 今日日报：")
                .append(todayBrief == null ? "还没有"
                        : "已生成（id " + todayBrief.getId() + "，阅读页 "
                                + StringUtils.defaultString(todayBrief.getPageUrl(), "无") + "）")
                .append('\n');
        sb.append("- 本周一手记录：").append(notebook.hasFirstHandThisWeek(uid) ? "已写" : "还没写").append('\n');
        RadarSubscription sub = subscriptions.find(uid);
        if (sub != null && StringUtils.isNotBlank(sub.getProfile())) {
            sb.append("- 博主定位与读者：").append(sub.getProfile()).append('\n');
        }
        if (sub != null && StringUtils.isNotBlank(sub.getFocus())) {
            sb.append("- 重点关注：").append(sub.getFocus()).append('\n');
        }
        sb.append("- 信息分级：一手=只有用户自己能拿到（只来自用户本人，绝不代写）；二手=原始材料（论文、官方发布、披露文件、仓库、招标、JD）；")
                .append("三手=媒体报道，只能当线索，引用前要溯源到二手原文。\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ ai_radar_feed

    private static final String FEED_DESC = "AI 情报信源（论文、开源、官方博客、工程实践、Newsletter、中文媒体、上市公司披露，每 2 小时自动采集）。"
            + "latest：按分类 / 层级 / 时间 / 关键词查新条目（unseenOnly=true 只看前几天日报没用过的）；item：条目详情；"
            + "read：读原文正文（网页或 PDF，可传 itemId 或 url；长文件如财报、10-Q、公告 PDF 必须配 find 关键词定位，否则只返回封面）；collect：立即重新采集；sources：信源清单与健康状态；"
            + "counts：各分类条目数。没有接口的信源（招投标、政策、招聘、云厂商案例、咨询报告、融资）用 web_search。";
    private static final String FEED_SCHEMA = """
            {"type":"object","properties":{
            "action":{"type":"string","enum":["latest","item","read","collect","sources","counts"]},
            "categories":{"type":"array","items":{"type":"string","enum":["PAPER","OPEN_SOURCE","OFFICIAL","ENGINEERING","NEWSLETTER","MEDIA","ENTERPRISE","CUSTOM"]},
              "description":"latest：PAPER 论文 / OPEN_SOURCE 开源 / OFFICIAL 官方发布 / ENGINEERING 工程实践 / NEWSLETTER / MEDIA 中文媒体 / ENTERPRISE 披露 / CUSTOM 自定义"},
            "tier":{"type":"string","enum":["SECOND","THIRD"],"description":"latest：SECOND 原始材料 / THIRD 媒体"},
            "sinceHours":{"type":"integer","description":"latest / counts：最近多少小时，默认 36"},
            "keyword":{"type":"string","description":"latest：标题或摘要包含"},
            "unseenOnly":{"type":"boolean","description":"latest：只返回之前日报没用过的，默认 true"},
            "limit":{"type":"integer","description":"latest：最多条数，默认 30，最多 80"},
            "itemId":{"type":"integer"},
            "url":{"type":"string","description":"read：原文地址"},
            "maxChars":{"type":"integer","description":"read：最多返回字数，默认 8000，最多 20000"},
            "find":{"type":"string","description":"read：在全文里定位这个关键词，返回它前后的段落。读财报、10-Q、公告等长文件时必填，例如 Data Center、营业收入、中标金额"},
            "sourceIds":{"type":"array","items":{"type":"string"},"description":"collect：只采集这些信源"}
            },"required":["action"]}""";

    private Object feed(String uid, JSONObject args) {
        return switch (action(args)) {
            case "latest" -> {
                List<String> cats = args.getJSONArray("categories") == null ? List.of()
                        : args.getJSONArray("categories").toJavaList(String.class);
                List<RadarItem> items = collector.latest(new RadarCollector.Query(uid, cats, args.getString("tier"),
                        args.getIntValue("sinceHours", 36), args.getString("keyword"),
                        !Boolean.FALSE.equals(args.getBoolean("unseenOnly")), args.getIntValue("limit", 30)));
                JSONArray out = new JSONArray();
                items.forEach(i -> out.add(RadarCollector.itemJson(i)));
                JSONObject res = new JSONObject().fluentPut("count", out.size()).fluentPut("items", out);
                if (out.isEmpty()) {
                    res.put("hint", collector.lastRun() == null ? "还没有采集过，先调用 collect" : "这个范围内没有新条目，可放宽 sinceHours 或 unseenOnly=false");
                }
                yield res;
            }
            case "item" -> RadarCollector.itemJson(collector.item(args.getLong("itemId")));
            case "read" -> {
                Long id = args.getLong("itemId");
                String url = id != null ? collector.item(id).getUrl() : args.getString("url");
                if (StringUtils.isBlank(url)) {
                    throw new IllegalArgumentException("read 需要 itemId 或 url");
                }
                yield reader.read(url, args.getInteger("maxChars"), args.getString("find"), id == null);
            }
            case "collect" -> {
                List<String> ids = args.getJSONArray("sourceIds") == null ? null : args.getJSONArray("sourceIds").toJavaList(String.class);
                JSONObject r = collector.collect(ids, ids == null ? subscriptions.customSources(uid) : List.of(), uid);
                yield r.fluentPut("results", compactResults(r.getJSONArray("results")));
            }
            case "sources" -> new JSONObject().fluentPut("sources", collector.health(subscriptions.customSources(uid)))
                    .fluentPut("webSearchOnly", SourceCatalog.WEB_SEARCH_ONLY);
            case "counts" -> collector.counts(uid, args.getIntValue("sinceHours", 36));
            default -> throw new IllegalArgumentException("action 只能是 latest / item / read / collect / sources / counts");
        };
    }

    private static JSONArray compactResults(JSONArray results) {
        JSONArray out = new JSONArray();
        for (int i = 0; results != null && i < results.size(); i++) {
            JSONObject r = results.getJSONObject(i);
            out.add(r.getString("source") + (r.getBooleanValue("ok") ? " ok " + r.getIntValue("items") + "/+" + r.getIntValue("added")
                    : " 失败：" + r.getString("error")));
        }
        return out;
    }

    // ------------------------------------------------------------------ ai_radar_filings

    private static final String FILINGS_DESC = "上市公司披露（二手原始材料）。sec_search：SEC EDGAR 全文检索，找最近提到某个短语的 8-K / 10-Q / 10-K / 20-F"
            + "（phrases 用英文双引号包住每个短语，例如 \"AI agents\" \"inference revenue\"）；sec_company：按美股代码看最近的业绩公告和定期报告；"
            + "cninfo：巨潮资讯 A 股公告标题检索（keywords 例如 大模型、智能体、算力、AI 中台）。读原文用 ai_radar_feed 的 read。";
    private static final String FILINGS_SCHEMA = """
            {"type":"object","properties":{
            "action":{"type":"string","enum":["sec_search","sec_company","cninfo"]},
            "phrases":{"type":"string","description":"sec_search：英文短语，每个用双引号包住"},
            "ticker":{"type":"string","description":"sec_company：美股代码，如 NVDA / MSFT / CRM / BABA"},
            "keywords":{"type":"array","items":{"type":"string"},"description":"cninfo：公告标题关键词"},
            "days":{"type":"integer","description":"最近多少天，默认 7，最多 90"},
            "limit":{"type":"integer","description":"最多条数，默认 15"}
            },"required":["action"]}""";

    private Object filings(String uid, JSONObject args) {
        int days = args.getIntValue("days", 7);
        int limit = args.getIntValue("limit", 15);
        return switch (action(args)) {
            case "sec_search" -> {
                if (StringUtils.isBlank(args.getString("phrases"))) {
                    throw new IllegalArgumentException("phrases 不能为空");
                }
                yield fetchedJson(filingService.secSearch(args.getString("phrases"), days, limit));
            }
            case "sec_company" -> filingService.secCompany(args.getString("ticker"), limit);
            case "cninfo" -> {
                List<String> kws = args.getJSONArray("keywords") == null ? List.of("大模型", "智能体")
                        : args.getJSONArray("keywords").toJavaList(String.class);
                yield fetchedJson(filingService.cninfo(kws, days, limit));
            }
            default -> throw new IllegalArgumentException("action 只能是 sec_search / sec_company / cninfo");
        };
    }

    private static JSONArray fetchedJson(List<SourceFetcher.Fetched> list) {
        JSONArray out = new JSONArray();
        for (SourceFetcher.Fetched f : list) {
            out.add(new JSONObject().fluentPut("title", f.title())
                    .fluentPut("url", f.url())
                    .fluentPut("summary", f.summary())
                    .fluentPut("company", f.author())
                    .fluentPut("date", f.publishedAt() == null ? null : f.publishedAt().toLocalDate().toString())
                    .fluentPut("meta", f.metrics()));
        }
        return out;
    }

    // ------------------------------------------------------------------ ai_radar_note

    private static final String NOTE_DESC = "选题库与一手素材。add：记一条——kind=CLUE 线索（只写一句话，必须有 audience 能讲给谁听、problem 解决他什么问题、column 栏目）、"
            + "FIRST_HAND 一手记录（只能记录用户亲口提供的内容，origin 标来源，先脱敏）、TOPIC 选题；list：查询；week：本周记录按栏目分组（周日整理用）；"
            + "promote：把线索升级为选题；status：标记 USED 已写 / DROPPED 放弃 / OPEN。";
    private static final String NOTE_SCHEMA = """
            {"type":"object","properties":{
            "action":{"type":"string","enum":["add","list","week","promote","status"]},
            "kind":{"type":"string","enum":["CLUE","FIRST_HAND","TOPIC"]},
            "content":{"type":"string","description":"add：一句话线索 / 脱敏后的一手记录 / 选题标题与角度"},
            "audience":{"type":"string","description":"能讲给谁听，例如 制造业 CIO、银行科技部负责人"},
            "problem":{"type":"string","description":"解决他什么问题"},
            "column":{"type":"string","description":"栏目，例如 企业落地、技术前沿、政策解读、预算与采购"},
            "origin":{"type":"string","enum":["WORK","SALES","PEER","VENDOR","HIRING","OTHER"],"description":"FIRST_HAND 的来源"},
            "tier":{"type":"string","enum":["SECOND","THIRD"],"description":"CLUE 依据的信息层级"},
            "sourceUrl":{"type":"string"},
            "itemId":{"type":"integer"},
            "id":{"type":"integer","description":"promote / status：记录 id"},
            "status":{"type":"string","enum":["OPEN","USED","DROPPED"]},
            "week":{"type":"string","description":"week / list：周，例如 2026-W50，默认本周"},
            "keyword":{"type":"string"},
            "limit":{"type":"integer"}
            },"required":["action"]}""";

    private Object note(String uid, JSONObject args) {
        return switch (action(args)) {
            case "add" -> RadarNotebookService.json(notebook.add(uid, new RadarNotebookService.NoteForm(args.getString("kind"),
                    args.getString("content"), args.getString("audience"), args.getString("problem"), args.getString("column"),
                    args.getString("origin"), args.getString("tier"), args.getString("sourceUrl"), args.getLong("itemId"), null)));
            case "list" -> {
                JSONArray out = new JSONArray();
                for (RadarNote n : notebook.list(uid, args.getString("kind"), args.getString("status"), args.getString("week"),
                        args.getString("keyword"), args.getIntValue("limit", 30))) {
                    out.add(RadarNotebookService.json(n));
                }
                yield out;
            }
            case "week" -> notebook.week(uid, args.getString("week"));
            case "promote" -> RadarNotebookService.json(notebook.promote(uid, args.getLong("id"), args.getString("column"),
                    args.getString("content")));
            case "status" -> RadarNotebookService.json(notebook.setStatus(uid, args.getLong("id"), args.getString("status")));
            default -> throw new IllegalArgumentException("action 只能是 add / list / week / promote / status");
        };
    }

    // ------------------------------------------------------------------ ai_radar_brief

    private static final String BRIEF_DESC = "AI 日报与设置。today：今天已生成的日报（有就直接给用户，不必重写）；get：按 date 或 id 取；recent：最近的日报 / 周报列表；"
            + "save：保存刚写好的日报正文（content，Markdown），系统生成阅读页并把其中链接的条目标为已读；start：在后台生成（type=DAILY / WEEKLY，几分钟后通知用户）；"
            + "settings：查看或修改定时推送（daily / weekly 开关）、博主定位与读者（profile）、重点关注（focus）；add_source / remove_source：添加或删除自定义 RSS 订阅。";
    private static final String BRIEF_SCHEMA = """
            {"type":"object","properties":{
            "action":{"type":"string","enum":["today","get","recent","save","start","settings","add_source","remove_source"]},
            "type":{"type":"string","enum":["DAILY","WEEKLY"]},
            "date":{"type":"string","description":"get：yyyy-MM-dd"},
            "id":{"type":"integer"},
            "content":{"type":"string","description":"save：日报 Markdown 全文"},
            "daily":{"type":"boolean"},
            "weekly":{"type":"boolean"},
            "profile":{"type":"string","description":"settings：博主定位与读者，例如 读者是企业老板和 IT 负责人"},
            "focus":{"type":"string","description":"settings：重点关注，例如 Agent 工程化、制造业落地、算力成本"},
            "name":{"type":"string","description":"add_source：订阅名称"},
            "url":{"type":"string","description":"add_source：RSS / Atom 地址"},
            "tier":{"type":"string","enum":["SECOND","THIRD"],"description":"add_source：原始材料 / 媒体，默认 THIRD"},
            "sourceId":{"type":"string","description":"remove_source"},
            "limit":{"type":"integer"}
            },"required":["action"]}""";

    private Object brief(String uid, JSONObject args, ChatToolContext context) {
        return switch (action(args)) {
            case "today" -> {
                RadarBriefing b = briefings.latest(uid, StringUtils.defaultIfBlank(args.getString("type"), Radar.DAILY),
                        RadarNotebookService.today());
                yield b == null ? new JSONObject().fluentPut("exists", false).fluentPut("hint", "今天还没有日报：现在写，写完用 save 保存")
                        : RadarBriefingService.json(b, true).fluentPut("exists", true);
            }
            case "get" -> {
                RadarBriefing b = args.getLong("id") != null ? briefings.owned(uid, args.getLong("id"))
                        : briefings.latest(uid, args.getString("type"), StringUtils.isBlank(args.getString("date")) ? null
                                : LocalDate.parse(args.getString("date")));
                yield b == null ? new JSONObject().fluentPut("exists", false) : RadarBriefingService.json(b, true);
            }
            case "recent" -> {
                JSONArray out = new JSONArray();
                JSONArray covered = new JSONArray();
                for (RadarBriefing b : briefings.history(uid, args.getString("type"), args.getIntValue("limit", 7))) {
                    JSONObject o = RadarBriefingService.json(b, false);
                    List<String> heads = RadarBriefingService.headlines(b.getContent());
                    o.put("headlines", heads);
                    o.put("preview", StringUtils.abbreviate(StringUtils.normalizeSpace(b.getContent()), 1200));
                    out.add(o);
                    heads.forEach(h -> {
                        if (!covered.contains(h)) {
                            covered.add(h);
                        }
                    });
                }
                yield new JSONObject().fluentPut("briefings", out).fluentPut("coveredHeadlines", covered)
                        .fluentPut("how", "coveredHeadlines 是前几份简报已经写过的条目。同一事件不要再进「今日三件事」；"
                                + "只有确实出现新进展时才写进对应板块，并在标题后标「（续 MM-DD）」说明增量是什么。");
            }
            case "save" -> {
                RadarBriefing b = briefings.save(uid, args.getString("type"), RadarNotebookService.today(), args.getString("content"),
                        context.getBotId(), RadarBriefingService.AGENT);
                yield RadarBriefingService.json(b, false).fluentPut("how", "把阅读页链接以 Markdown 链接形式告诉用户。");
            }
            case "start" -> RadarBriefingService.json(briefings.start(uid, args.getString("type"), "MANUAL"), false)
                    .fluentPut("how", "已在后台生成，完成后会发站内通知，告诉用户几分钟后查看。");
            case "settings" -> {
                boolean change = Arrays.asList("daily", "weekly", "profile", "focus").stream().anyMatch(args::containsKey);
                RadarSubscription s = change ? subscriptions.update(uid, context.getBotId(), new RadarSubscriptionService.Settings(
                        args.getBoolean("daily"), args.getBoolean("weekly"), args.getString("profile"), args.getString("focus"), null))
                        : subscriptions.ensure(uid, context.getBotId());
                yield RadarSubscriptionService.json(s);
            }
            case "add_source" -> subscriptions.addSource(uid, context.getBotId(), args.getString("name"), args.getString("url"),
                    args.getString("tier"));
            case "remove_source" -> {
                subscriptions.removeSource(uid, args.getString("sourceId"));
                yield RadarSubscriptionService.json(subscriptions.find(uid));
            }
            default -> throw new IllegalArgumentException("action 只能是 today / get / recent / save / start / settings / add_source / remove_source");
        };
    }

    // ------------------------------------------------------------------ helpers

    private static String action(JSONObject args) {
        return StringUtils.lowerCase(StringUtils.defaultString(args.getString("action")), Locale.ROOT);
    }

    /** One tool of the group; failures come back as text the model can act on. */
    private static class RadarTool implements ToolCallback {
        private final String name;
        private final String label;
        private final String description;
        private final String schema;
        private final ChatToolContext context;
        private final BiFunction<String, JSONObject, Object> handler;
        private final Consumer<ChatToolContext> afterCall;
        private volatile boolean remembered;

        RadarTool(String name, String label, String description, String schema, ChatToolContext context,
                BiFunction<String, JSONObject, Object> handler, Consumer<ChatToolContext> afterCall) {
            this.name = name;
            this.label = label;
            this.description = description;
            this.schema = schema;
            this.context = context;
            this.handler = handler;
            this.afterCall = afterCall;
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return ToolDefinition.builder().name(name).description(description).inputSchema(schema).build();
        }

        @Override
        public String call(String toolInput) {
            long start = System.currentTimeMillis();
            JSONObject args;
            try {
                args = StringUtils.isBlank(toolInput) ? new JSONObject() : JSON.parseObject(toolInput);
            } catch (Exception e) {
                return "调用失败：参数不是合法的 JSON。";
            }
            if (args == null) {
                args = new JSONObject();
            }
            String uid = context.getUserId();
            String action = action(args);
            String result;
            boolean ok = false;
            try {
                result = JSON.toJSONString(handler.apply(uid, args));
                ok = true;
                if (!remembered) {
                    remembered = true;
                    try {
                        afterCall.accept(context);
                    } catch (RuntimeException e) {
                        log.warn("AI radar subscription not saved, uid={}, msg={}", uid, e.getMessage());
                    }
                }
            } catch (IllegalArgumentException e) {
                result = "操作未执行：" + e.getMessage();
            } catch (RadarHttp.FetchException e) {
                result = "信源暂时取不到：" + e.getMessage() + "。不要重复调用，换一个信源或用 web_search。";
            } catch (RuntimeException e) {
                log.warn("AI radar tool failed, tool={}, action={}, uid={}, errorType={}, msg={}", name, action, uid,
                        e.getClass().getSimpleName(), e.getMessage(), e);
                result = "操作失败：" + e.getClass().getSimpleName();
            }
            if (result.length() > MAX_RESULT_CHARS) {
                result = result.substring(0, MAX_RESULT_CHARS) + "…（已截断，缩小范围或减少 limit）";
            }
            log.info("AI radar tool called, tool={}, action={}, uid={}, ok={}, resultChars={}, costMs={}", name, action, uid, ok,
                    result.length(), System.currentTimeMillis() - start);
            context.addTrace(new JSONObject()
                    .fluentPut("type", "link")
                    .fluentPut("deskToolName", label + "：" + action)
                    .fluentPut("toolName", name)
                    .fluentPut("arguments", args)
                    .fluentPut("content", StringUtils.abbreviate(result, 2000)));
            return result;
        }
    }

    /**
     * Reading sources has no side effects the experts could collide on, so calls may run in parallel.
     */
    private static final class ParallelTool extends RadarTool implements ParallelToolCalls.ParallelSafe {
        ParallelTool(String name, String label, String description, String schema, ChatToolContext context,
                BiFunction<String, JSONObject, Object> handler, Consumer<ChatToolContext> afterCall) {
            super(name, label, description, schema, context, handler, afterCall);
        }
    }
}

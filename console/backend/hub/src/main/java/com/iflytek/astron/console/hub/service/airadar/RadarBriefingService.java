package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.commons.data.UserInfoDataService;
import com.iflytek.astron.console.commons.entity.bot.ChatBotBase;
import com.iflytek.astron.console.commons.entity.user.UserInfo;
import com.iflytek.astron.console.commons.service.bot.ChatBotDataService;
import com.iflytek.astron.console.hub.dto.notification.SendNotificationRequest;
import com.iflytek.astron.console.hub.entity.airadar.RadarBriefing;
import com.iflytek.astron.console.hub.entity.airadar.RadarItem;
import com.iflytek.astron.console.hub.entity.airadar.RadarSubscription;
import com.iflytek.astron.console.hub.enums.NotificationType;
import com.iflytek.astron.console.hub.mapper.airadar.RadarBriefingMapper;
import com.iflytek.astron.console.hub.mapper.airadar.RadarItemMapper;
import com.iflytek.astron.console.hub.service.chat.springai.AgentToolCallbackResolver;
import com.iflytek.astron.console.hub.service.chat.springai.ChatToolContext;
import com.iflytek.astron.console.hub.service.chat.springai.PreparedSubAgent;
import com.iflytek.astron.console.hub.service.chat.springai.SubAgentPreparer;
import com.iflytek.astron.console.hub.service.chat.springai.SubAgentToolFactory;
import com.iflytek.astron.console.hub.service.notification.NotificationService;
import com.iflytek.astron.console.toolkit.util.RedisUtil;
import com.iflytek.astron.console.toolkit.util.S3Util;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Daily and weekly briefings. A briefing is the Markdown answer of the user's radar agent (written
 * in chat, or by a scheduled run without a chat); saving it renders a reading page in object
 * storage, marks the items it links as seen so tomorrow's briefing does not repeat them, and
 * notifies the user.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RadarBriefingService {

    private static final Pattern LINK = Pattern.compile("https?://[^\\s)\\]>\"'，。、；]+");
    private static final String AUTO = "AUTO";
    private static final String MANUAL = "MANUAL";
    public static final String AGENT = "AGENT";

    private final AiRadarProperties props;
    private final RadarBriefingMapper briefingMapper;
    private final RadarItemMapper itemMapper;
    private final RadarCollector collector;
    private final RadarSubscriptionService subscriptionService;
    private final RadarNotebookService notebookService;
    private final SubAgentPreparer subAgentPreparer;
    /**
     * Looked up when a run starts: the factory depends on the tool resolver, which builds this group's
     * tools.
     */
    private final ObjectProvider<SubAgentToolFactory> subAgentToolFactory;
    private final ChatBotDataService chatBotDataService;
    private final UserInfoDataService userInfoDataService;
    private final NotificationService notificationService;
    private final S3Util s3Util;
    private final RedisUtil redisUtil;

    private final AtomicInteger threadIds = new AtomicInteger();
    private final ExecutorService executor = new ThreadPoolExecutor(1, 2, 60, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(50), r -> {
                Thread t = new Thread(r, "ai-radar-brief-" + threadIds.incrementAndGet());
                t.setDaemon(true);
                return t;
            });

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    // ------------------------------------------------------------------ save / read

    /** Stores a finished briefing (from chat or a scheduled run) and renders its page. */
    public RadarBriefing save(String uid, String type, LocalDate day, String content, Integer botId, String trigger) {
        if (StringUtils.isBlank(content) || content.trim().length() < 80) {
            throw new IllegalArgumentException("简报内容太短，没有保存");
        }
        String t = normalizeType(type);
        RadarBriefing b = new RadarBriefing();
        b.setUid(uid);
        b.setBriefDate(day == null ? RadarNotebookService.today() : day);
        b.setBriefType(t);
        b.setTriggerType(StringUtils.defaultIfBlank(trigger, AGENT));
        b.setBotId(botId);
        b.setStatus(Radar.RUNNING);
        b.setCreateTime(LocalDateTime.now(SourceFetcher.ZONE));
        briefingMapper.insert(b);
        finish(b, content, System.currentTimeMillis());
        return b;
    }

    public RadarBriefing latest(String uid, String type, LocalDate day) {
        var w = Wrappers.lambdaQuery(RadarBriefing.class)
                .eq(RadarBriefing::getUid, uid)
                .eq(RadarBriefing::getBriefType, normalizeType(type))
                .eq(RadarBriefing::getStatus, Radar.DONE);
        if (day != null) {
            w.eq(RadarBriefing::getBriefDate, day);
        }
        return briefingMapper.selectOne(w.orderByDesc(RadarBriefing::getId).last("limit 1"));
    }

    public List<RadarBriefing> history(String uid, String type, int limit) {
        var w = Wrappers.lambdaQuery(RadarBriefing.class).eq(RadarBriefing::getUid, uid);
        if (StringUtils.isNotBlank(type)) {
            w.eq(RadarBriefing::getBriefType, normalizeType(type));
        }
        return briefingMapper.selectList(w.orderByDesc(RadarBriefing::getId).last("limit " + Math.max(1, Math.min(limit, 60))));
    }

    public RadarBriefing owned(String uid, Long id) {
        RadarBriefing b = id == null ? null : briefingMapper.selectById(id);
        if (b == null || !StringUtils.equals(b.getUid(), uid)) {
            throw new IllegalArgumentException("简报不存在：" + id);
        }
        return b;
    }

    // ------------------------------------------------------------------ background runs

    /** Starts a briefing run without a chat; returns at once with the RUNNING record. */
    public RadarBriefing start(String uid, String type, String trigger) {
        RadarSubscription sub = subscriptionService.find(uid);
        if (sub == null || sub.getBotId() == null) {
            throw new IllegalArgumentException("还没有绑定写简报的智能体：先和「AI 前沿情报主编」对话一次");
        }
        String t = normalizeType(type);
        String lockToken = UUID.randomUUID().toString();
        if (!redisUtil.tryLock(lockKey(uid), (long) (props.getBriefingBudgetMinutes() + 5) * 60, lockToken)) {
            throw new IllegalArgumentException("上一份简报还在生成中，请稍后再看");
        }
        RadarBriefing b = new RadarBriefing();
        b.setUid(uid);
        b.setBriefDate(RadarNotebookService.today());
        b.setBriefType(t);
        b.setTriggerType(StringUtils.defaultIfBlank(trigger, MANUAL));
        b.setBotId(sub.getBotId());
        b.setStatus(Radar.RUNNING);
        b.setCreateTime(LocalDateTime.now(SourceFetcher.ZONE));
        briefingMapper.insert(b);
        try {
            executor.execute(() -> execute(b, sub, lockToken));
        } catch (RejectedExecutionException e) {
            redisUtil.unlock(lockKey(uid), lockToken);
            fail(b, "任务队列已满，请稍后再试", System.currentTimeMillis());
        }
        log.info("AI radar briefing queued, uid={}, briefingId={}, type={}, trigger={}", uid, b.getId(), t, b.getTriggerType());
        return b;
    }

    /** Scheduled entry: skips users who already have today's briefing of this type. */
    public void runScheduled(String uid, String type) {
        if (latest(uid, type, RadarNotebookService.today()) != null) {
            log.info("AI radar scheduled briefing skipped: already done, uid={}, type={}", uid, type);
            return;
        }
        try {
            start(uid, type, AUTO);
        } catch (IllegalArgumentException e) {
            log.info("AI radar scheduled briefing skipped, uid={}, type={}, reason={}", uid, type, e.getMessage());
        }
    }

    private void execute(RadarBriefing b, RadarSubscription sub, String lockToken) {
        String uid = b.getUid();
        long start = System.currentTimeMillis();
        ChatToolContext context = new ChatToolContext(uid);
        context.setBotId(b.getBotId());
        context.setLongRunning(true);
        context.setDeadlineMillis(start + props.getBriefingBudgetMinutes() * 60_000L);
        try {
            LocalDateTime last = collector.lastRun();
            if (last == null || last.isBefore(LocalDateTime.now(SourceFetcher.ZONE).minusMinutes(props.getFreshMinutes()))) {
                collector.collect(null, subscriptionService.customSources(uid), uid);
            }
            ChatBotBase base = chatBotDataService.findById(b.getBotId()).orElse(null);
            if (base == null || Objects.equals(base.getIsDelete(), 1)) {
                fail(b, "写简报的智能体不存在或已删除", start);
                return;
            }
            if (!AgentToolCallbackResolver.parseBuiltinTools(base.getBuiltinTools()).contains(RadarToolFactory.GROUP)) {
                fail(b, "智能体「" + base.getBotName() + "」没有开启 AI 情报工具", start);
                return;
            }
            UserInfo user = userInfoDataService.findByUid(uid).orElse(null);
            if (user == null) {
                fail(b, "用户不存在", start);
                return;
            }
            List<PreparedSubAgent> prepared = subAgentPreparer.prepareForUser("[{\"botId\":" + base.getId() + "}]",
                    base.getUid(), base.getSpaceId(), user, base.getSpaceId(), !Objects.equals(base.getUid(), uid));
            List<ToolCallback> tools = prepared.isEmpty() ? List.of() : subAgentToolFactory.getObject().build(prepared, context);
            if (tools.isEmpty()) {
                fail(b, "智能体「" + base.getBotName() + "」未发布或模型不可用", start);
                return;
            }
            log.info("AI radar briefing started, uid={}, briefingId={}, botId={}, type={}", uid, b.getId(), b.getBotId(),
                    b.getBriefType());
            String answer = tools.get(0).call(new JSONObject().fluentPut("query", prompt(b, sub)).toJSONString());
            if (StringUtils.isBlank(answer) || answer.startsWith("调用智能体") || answer.startsWith("剩余时间不足")
                    || answer.startsWith("对话已结束") || answer.trim().length() < 80) {
                fail(b, StringUtils.abbreviate(StringUtils.defaultIfBlank(answer, "智能体没有返回内容"), 500), start);
                return;
            }
            finish(b, answer, start);
        } catch (RuntimeException e) {
            log.warn("AI radar briefing failed, uid={}, briefingId={}, errorType={}, msg={}", uid, b.getId(),
                    e.getClass().getSimpleName(), e.getMessage(), e);
            fail(b, "生成失败：" + e.getClass().getSimpleName(), start);
        } finally {
            context.cancel();
            redisUtil.unlock(lockKey(uid), lockToken);
        }
    }

    /** The instruction of a scheduled run; the agent's skills hold the method and the format. */
    String prompt(RadarBriefing b, RadarSubscription sub) {
        LocalDate day = b.getBriefDate();
        String weekday = day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.CHINA);
        StringBuilder sb = new StringBuilder();
        if (Radar.WEEKLY.equals(b.getBriefType())) {
            sb.append("【系统定时任务：每周选题库整理】本周 ")
                    .append(RadarNotebookService.weekKey(day))
                    .append("（截至 ")
                    .append(day)
                    .append(" ")
                    .append(weekday)
                    .append("）。\n按「选题库与一手素材」技能，把本周的线索整理进选题库：用 ai_radar_note 的 week 读本周记录，")
                    .append("按栏目归类，把值得写的线索 promote 成选题，给出下周 3 个优先选题（各写清讲给谁听、解决什么问题、需要补的一手或二手材料），")
                    .append("并检查本周是否完成了一手记录。最后用 ai_radar_brief 的 recent 看本周日报，补充本周最重要的 3 个趋势判断。\n");
        } else {
            sb.append("【系统定时任务：每日 AI 前沿简报】日期 ")
                    .append(day)
                    .append("（")
                    .append(weekday)
                    .append("）。\n")
                    .append("按「每日 AI 前沿简报」技能生成今日简报：同时把任务交给技术前沿研究员、企业落地分析师、政策与资本观察员，")
                    .append("汇总后按技能里的格式输出。只写过去 24–36 小时的新信息；用 ai_radar_feed 的 latest（unseenOnly=true）避免和前几天重复。\n");
        }
        sb.append("这次没有用户在线，不要提问；完成后直接输出 Markdown 正文，系统会自动保存、生成阅读页并通知用户，不要调用 ai_radar_brief 的 save。\n")
                .append("正文控制在 4500 字以内（单次输出有长度上限）；「信源覆盖」一节由系统自动追加，不要写。\n");
        if (StringUtils.isNotBlank(sub.getProfile())) {
            sb.append("\n## 博主定位与读者\n").append(sub.getProfile()).append('\n');
        }
        if (StringUtils.isNotBlank(sub.getFocus())) {
            sb.append("\n## 重点关注\n").append(sub.getFocus()).append('\n');
        }
        sb.append("\n## 本周一手记录\n")
                .append(notebookService.hasFirstHandThisWeek(b.getUid()) ? "已完成"
                        : "还没有：在简报末尾提醒用户本周写一条一手记录（给出 2 个具体的写作提示）")
                .append('\n');
        sb.append("\n## 信源状态（系统已取好）\n");
        JSONArray health = collector.health(subscriptionService.customSources(b.getUid()));
        List<String> down = new ArrayList<>();
        for (int i = 0; i < health.size(); i++) {
            JSONObject h = health.getJSONObject(i);
            if (Boolean.FALSE.equals(h.getBoolean("lastOk"))) {
                down.add(h.getString("name") + "（" + StringUtils.abbreviate(h.getString("lastError"), 60) + "）");
            }
        }
        sb.append("- 过去 36 小时新条目：").append(collector.counts(b.getUid(), 36)).append('\n');
        sb.append("- 未取到的信源：").append(down.isEmpty() ? "无" : String.join("；", down)).append('\n');
        return sb.toString();
    }

    private void finish(RadarBriefing b, String content, long start) {
        String body = content.trim().replaceFirst("(?s)\\n#{1,3}\\s*信源覆盖.*$", "").trim();
        // The agent sometimes narrates its steps before the title; the briefing starts at the title.
        int title = body.startsWith("# ") ? 0 : body.indexOf("\n# ");
        if (title > 0 && title < 600) {
            body = body.substring(title + 1);
        }
        if (body.length() > 4000 && !body.matches("(?s).*[。！？）)\\]】」.!?*]\\s*$")) {
            body += "\n\n> （正文在这里被截断：超出模型单次输出长度。可以在对话里说「继续写完今天的日报」。）";
        }
        if (Radar.DAILY.equals(b.getBriefType())) {
            body += coverage(b.getUid());
        }
        b.setContent(body);
        b.setStatus(Radar.DONE);
        b.setCostMs((int) (System.currentTimeMillis() - start));
        Set<Long> used = linkedItems(body);
        b.setItemCount(used.size());
        try {
            String key = "ai-radar/briefings/" + b.getBriefDate() + "/" + b.getBriefType().toLowerCase(Locale.ROOT) + "-"
                    + RadarCollector.hash(b.getUid()).substring(0, 8) + "-" + UUID.randomUUID().toString().substring(0, 8) + ".html";
            s3Util.putObject(key, page(b).getBytes(StandardCharsets.UTF_8), "text/html; charset=utf-8");
            b.setPageKey(key);
            b.setPageUrl(s3Util.getS3Url(key));
        } catch (RuntimeException e) {
            log.warn("AI radar briefing page not stored, briefingId={}, errorType={}", b.getId(), e.getClass().getSimpleName());
        }
        b.setUpdateTime(LocalDateTime.now(SourceFetcher.ZONE));
        briefingMapper.updateById(b);
        int seen = collector.markSeen(b.getUid(), used, b.getBriefDate());
        log.info("AI radar briefing done, uid={}, briefingId={}, type={}, chars={}, linkedItems={}, newlySeen={}, costMs={}",
                b.getUid(), b.getId(), b.getBriefType(), body.length(), used.size(), seen, b.getCostMs());
        notifyUser(b, true);
    }

    private void fail(RadarBriefing b, String error, long start) {
        b.setStatus(Radar.FAILED);
        b.setError(StringUtils.left(error, 1000));
        b.setCostMs((int) (System.currentTimeMillis() - start));
        b.setUpdateTime(LocalDateTime.now(SourceFetcher.ZONE));
        briefingMapper.updateById(b);
        log.warn("AI radar briefing not completed, uid={}, briefingId={}, error={}", b.getUid(), b.getId(), error);
        if (AUTO.equals(b.getTriggerType())) {
            notifyUser(b, false);
        }
    }

    /** The coverage section, from the collector's own records rather than the model. */
    private String coverage(String uid) {
        JSONArray health = collector.health(subscriptionService.customSources(uid));
        int ok = 0;
        List<String> down = new ArrayList<>();
        for (int i = 0; i < health.size(); i++) {
            JSONObject h = health.getJSONObject(i);
            if (Boolean.FALSE.equals(h.getBoolean("lastOk"))) {
                down.add(h.getString("name"));
            } else if (Boolean.TRUE.equals(h.getBoolean("lastOk"))) {
                ok++;
            }
        }
        JSONObject counts = collector.counts(uid, 36);
        List<String> parts = new ArrayList<>();
        counts.forEach((k, v) -> parts.add(k + " " + v));
        LocalDateTime last = collector.lastRun();
        return "\n\n## 信源覆盖\n\n- 采集：" + ok + " 个信源正常" + (down.isEmpty() ? "" : "，未取到：" + String.join("、", down))
                + (last == null ? "" : "（最近一次 " + last.toString().replace('T', ' ').substring(0, 16) + "）")
                + "\n- 过去 36 小时新条目：" + (parts.isEmpty() ? "无" : String.join("、", parts))
                + "\n- 另用联网搜索补充：招投标、招聘、云厂商案例、咨询报告、政策原文、融资（这些信源没有可用接口）。\n";
    }

    /** Items whose URL appears in the briefing. */
    private Set<Long> linkedItems(String content) {
        Set<String> hashes = new LinkedHashSet<>();
        Matcher m = LINK.matcher(content);
        while (m.find() && hashes.size() < 300) {
            hashes.add(RadarCollector.hash(m.group()));
        }
        if (hashes.isEmpty()) {
            return Set.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        itemMapper.selectList(Wrappers.lambdaQuery(RadarItem.class).select(RadarItem::getId).in(RadarItem::getUrlHash, hashes))
                .forEach(i -> ids.add(i.getId()));
        return ids;
    }

    // ------------------------------------------------------------------ page

    private static final Parser PARSER = Parser.builder().extensions(List.of(TablesExtension.create())).build();
    private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
            .extensions(List.of(TablesExtension.create()))
            .escapeHtml(true)
            .sanitizeUrls(true)
            .build();

    String page(RadarBriefing b) {
        String title = (Radar.WEEKLY.equals(b.getBriefType()) ? "AI 选题周报 " : "AI 前沿日报 ") + b.getBriefDate();
        String html = RENDERER.render(PARSER.parse(b.getContent()))
                .replace("<a href=", "<a target=\"_blank\" rel=\"noopener noreferrer\" href=");
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + escape(title) + "</title><style>"
                + "body{margin:0;background:#f6f7f9;color:#1f2329;font:16px/1.75 -apple-system,BlinkMacSystemFont,'PingFang SC','Microsoft YaHei',sans-serif}"
                + ".wrap{max-width:820px;margin:0 auto;padding:32px 20px 64px}"
                + ".card{background:#fff;border-radius:12px;padding:28px 32px;box-shadow:0 1px 3px rgba(0,0,0,.06)}"
                + "h1{font-size:26px;margin:0 0 8px}h2{font-size:20px;margin:28px 0 12px;padding-left:10px;border-left:4px solid #2f6fed}"
                + "h3{font-size:17px;margin:20px 0 8px}a{color:#2f6fed;text-decoration:none}a:hover{text-decoration:underline}"
                + "blockquote{margin:12px 0;padding:8px 16px;background:#f2f6ff;border-left:3px solid #2f6fed;color:#3b4250}"
                + "table{border-collapse:collapse;width:100%;font-size:14px;margin:12px 0}th,td{border:1px solid #e5e6eb;padding:6px 10px;text-align:left}"
                + "th{background:#f5f6f8}code{background:#f2f3f5;padding:1px 5px;border-radius:4px;font-size:14px}"
                + ".meta{color:#86909c;font-size:13px;margin-bottom:20px}.foot{color:#86909c;font-size:12px;margin-top:24px;text-align:center}"
                + "</style></head><body><div class=\"wrap\"><div class=\"card\">"
                + "<div class=\"meta\">" + escape(title) + " · 生成于 " + escape(LocalDateTime.now(SourceFetcher.ZONE)
                        .toString()
                        .replace('T', ' ')
                        .substring(0, 16))
                + "</div>"
                + html + "</div><div class=\"foot\">由「AI 前沿情报主编」生成。信息分级：二手=原始材料（论文、官方发布、披露文件、仓库），三手=媒体报道（只作线索）。"
                + "在智能体对话里说「今天的简报」可以继续追问。</div></div></body></html>";
    }

    private static String escape(String s) {
        return StringUtils.defaultString(s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    // ------------------------------------------------------------------ helpers

    private void notifyUser(RadarBriefing b, boolean ok) {
        try {
            String name = Radar.WEEKLY.equals(b.getBriefType()) ? "AI 选题周报" : "AI 前沿日报";
            SendNotificationRequest request = new SendNotificationRequest();
            request.setType(NotificationType.PERSONAL);
            request.setTitle(name + " " + b.getBriefDate().toString().substring(5) + (ok ? " 已生成" : " 未完成"));
            String body = ok ? StringUtils.abbreviate(StringUtils.normalizeSpace(headline(b.getContent())), 120) : b.getError();
            request.setBody(StringUtils.defaultString(body));
            JSONObject payload = new JSONObject().fluentPut("briefingId", b.getId());
            if (ok && StringUtils.isNotBlank(b.getPageUrl())) {
                payload.put("outlink", b.getPageUrl());
            } else if (b.getBotId() != null) {
                payload.put("outlink", "/chat/" + b.getBotId());
            }
            request.setPayload(payload.toJSONString());
            request.setReceiverUids(List.of(b.getUid()));
            notificationService.sendNotification(request);
        } catch (Exception e) {
            log.warn("AI radar notification failed, uid={}, briefingId={}, errorType={}", b.getUid(), b.getId(),
                    e.getClass().getSimpleName());
        }
    }

    /** First lines after the title, without Markdown marks. */
    private static String headline(String content) {
        StringBuilder sb = new StringBuilder();
        for (String line : StringUtils.defaultString(content).split("\\R")) {
            String t = line.replaceAll("[#>*`_\\[\\]|]", "").replaceAll("\\(https?://[^)]*\\)", "").trim();
            if (t.isEmpty() || line.startsWith("# ")) {
                continue;
            }
            sb.append(t).append(' ');
            if (sb.length() > 160) {
                break;
            }
        }
        return sb.toString();
    }

    static String normalizeType(String type) {
        String t = StringUtils.upperCase(StringUtils.defaultIfBlank(type, Radar.DAILY), Locale.ROOT);
        if (!Radar.DAILY.equals(t) && !Radar.WEEKLY.equals(t)) {
            throw new IllegalArgumentException("type 只能是 DAILY / WEEKLY");
        }
        return t;
    }

    public static boolean isSunday(LocalDate d) {
        return d.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /** A list item: "1. ", "- " or "* ", optionally followed by a bolded headline. */
    private static final Pattern LIST_ITEM = Pattern.compile("^\\s*(?:[-*]|\\d+[.)])\\s+(.*)$");
    private static final Pattern FIRST_BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");
    /** Field labels of the format, not headlines. */
    private static final List<String> LABELS = List.of("选题", "讲给谁听", "解决什么问题", "还缺", "对谁有用", "意味着",
            "行动点", "需要补的材料", "依据", "栏目", "讲给谁", "状态", "优先级");
    /** Sections that hold suggestions and reminders rather than events. */
    private static final Pattern SKIP_SECTION = Pattern.compile("^#{1,3}\\s*(.*(选题建议|一手记录|信源覆盖|趋势判断|优先).*)$");

    /**
     * The headlines a briefing already used, taken from its list items. Used to stop the next briefing
     * from leading with the same event again.
     */
    public static List<String> headlines(String content) {
        List<String> out = new ArrayList<>();
        boolean skip = false;
        for (String raw : StringUtils.defaultString(content).split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("#")) {
                skip = SKIP_SECTION.matcher(line).matches();
                continue;
            }
            Matcher item = LIST_ITEM.matcher(line);
            if (skip || !item.matches()) {
                continue;
            }
            Matcher bold = FIRST_BOLD.matcher(item.group(1));
            String head = bold.find() ? bold.group(1) : item.group(1);
            // Keep only the event itself: drop anything after the first field separator or dash.
            head = StringUtils.substringBefore(StringUtils.substringBefore(head, "|"), "——").strip();
            head = StringUtils.stripStart(head, "：:·、 ").strip();
            head = StringUtils.left(head, 90);
            if (head.length() < 4 || LABELS.contains(head) || out.contains(head)) {
                continue;
            }
            out.add(head);
            if (out.size() >= 40) {
                break;
            }
        }
        return out;
    }

    public static JSONObject json(RadarBriefing b, boolean withContent) {
        JSONObject o = new JSONObject()
                .fluentPut("id", b.getId())
                .fluentPut("date", b.getBriefDate() == null ? null : b.getBriefDate().toString())
                .fluentPut("type", b.getBriefType())
                .fluentPut("trigger", b.getTriggerType())
                .fluentPut("status", b.getStatus())
                .fluentPut("pageUrl", b.getPageUrl())
                .fluentPut("linkedItems", b.getItemCount())
                .fluentPut("error", b.getError())
                .fluentPut("costMs", b.getCostMs())
                .fluentPut("created", b.getCreateTime() == null ? null : b.getCreateTime().toString().replace('T', ' '));
        if (withContent) {
            o.put("content", b.getContent());
        }
        return o;
    }

    private static String lockKey(String uid) {
        return "ai-radar:brief:" + uid;
    }
}

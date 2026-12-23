package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.hub.entity.airadar.RadarNote;
import com.iflytek.astron.console.hub.mapper.airadar.RadarNoteMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.IsoFields;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The blogger's notebook, following the routine "only one sentence per useful item, the topic
 * library every Sunday, one first-hand note every week":
 * <ul>
 * <li>{@code CLUE}: one sentence — who this can be told to and what problem it solves.</li>
 * <li>{@code FIRST_HAND}: a de-identified note only the user has (work, customers, peers, vendors,
 * hiring). The agents never write these on their own.</li>
 * <li>{@code TOPIC}: a topic in the library, with its column, usually promoted from clues.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RadarNotebookService {

    private static final Set<String> KINDS = Set.of(Radar.NOTE_FIRST_HAND, Radar.NOTE_CLUE, Radar.NOTE_TOPIC);
    private static final Set<String> STATUSES = Set.of(Radar.OPEN, Radar.USED, Radar.DROPPED);

    private final RadarNoteMapper mapper;

    public record NoteForm(String kind, String content, String audience, String problem, String column, String origin,
            String tier, String sourceUrl, Long itemId, Long parentId) {}

    public RadarNote add(String uid, NoteForm f) {
        String kind = StringUtils.upperCase(StringUtils.trimToEmpty(f.kind()), Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new IllegalArgumentException("kind 只能是 FIRST_HAND / CLUE / TOPIC");
        }
        if (StringUtils.isBlank(f.content())) {
            throw new IllegalArgumentException("content 不能为空");
        }
        if (Radar.NOTE_CLUE.equals(kind) && (StringUtils.isBlank(f.audience()) || StringUtils.isBlank(f.problem()))) {
            throw new IllegalArgumentException("线索必须写清 audience（能讲给谁听）和 problem（解决他什么问题）");
        }
        String origin = null;
        if (Radar.NOTE_FIRST_HAND.equals(kind)) {
            origin = StringUtils.upperCase(StringUtils.defaultIfBlank(f.origin(), "OTHER"), Locale.ROOT);
            if (!Radar.FIRST_HAND_SOURCES.containsKey(origin)) {
                throw new IllegalArgumentException("origin 只能是 " + String.join(" / ", Radar.FIRST_HAND_SOURCES.keySet()));
            }
        }
        RadarNote n = new RadarNote();
        n.setUid(uid);
        n.setKind(kind);
        n.setOrigin(origin);
        n.setContent(StringUtils.left(f.content().trim(), 2000));
        n.setAudience(StringUtils.left(f.audience(), 255));
        n.setProblem(StringUtils.left(f.problem(), 500));
        n.setColumnName(StringUtils.left(f.column(), 64));
        n.setTier(Radar.NOTE_FIRST_HAND.equals(kind) ? Radar.FIRST : StringUtils.left(f.tier(), 8));
        n.setSourceUrl(StringUtils.left(f.sourceUrl(), 1024));
        n.setItemId(f.itemId());
        n.setParentId(f.parentId());
        n.setStatus(Radar.OPEN);
        n.setWeekKey(weekKey(today()));
        n.setCreateTime(LocalDateTime.now(SourceFetcher.ZONE));
        n.setUpdateTime(n.getCreateTime());
        mapper.insert(n);
        log.info("AI radar note added, uid={}, id={}, kind={}, column={}", uid, n.getId(), kind, n.getColumnName());
        return n;
    }

    /** Topic from a clue: keeps the clue's audience and problem unless overridden. */
    public RadarNote promote(String uid, Long clueId, String column, String content) {
        RadarNote clue = owned(uid, clueId);
        RadarNote topic = add(uid, new NoteForm(Radar.NOTE_TOPIC, StringUtils.defaultIfBlank(content, clue.getContent()),
                clue.getAudience(), clue.getProblem(), StringUtils.defaultIfBlank(column, clue.getColumnName()), null,
                clue.getTier(), clue.getSourceUrl(), clue.getItemId(), clue.getId()));
        setStatus(uid, clueId, Radar.USED);
        return topic;
    }

    public RadarNote setStatus(String uid, Long id, String status) {
        String s = StringUtils.upperCase(StringUtils.trimToEmpty(status), Locale.ROOT);
        if (!STATUSES.contains(s)) {
            throw new IllegalArgumentException("status 只能是 OPEN / USED / DROPPED");
        }
        RadarNote n = owned(uid, id);
        n.setStatus(s);
        n.setUpdateTime(LocalDateTime.now(SourceFetcher.ZONE));
        mapper.updateById(n);
        return n;
    }

    public List<RadarNote> list(String uid, String kind, String status, String week, String keyword, int limit) {
        var w = Wrappers.lambdaQuery(RadarNote.class).eq(RadarNote::getUid, uid);
        if (StringUtils.isNotBlank(kind)) {
            w.eq(RadarNote::getKind, kind.toUpperCase(Locale.ROOT));
        }
        if (StringUtils.isNotBlank(status)) {
            w.eq(RadarNote::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (StringUtils.isNotBlank(week)) {
            w.eq(RadarNote::getWeekKey, week);
        }
        if (StringUtils.isNotBlank(keyword)) {
            w.and(x -> x.like(RadarNote::getContent, keyword)
                    .or()
                    .like(RadarNote::getAudience, keyword)
                    .or()
                    .like(RadarNote::getColumnName, keyword));
        }
        return mapper.selectList(w.orderByDesc(RadarNote::getId).last("limit " + Math.max(1, Math.min(limit, 200))));
    }

    /** This week's notebook grouped for the Sunday topic-library session. */
    public JSONObject week(String uid, String weekKey) {
        String week = StringUtils.defaultIfBlank(weekKey, weekKey(today()));
        List<RadarNote> notes = list(uid, null, null, week, null, 200);
        Map<String, JSONArray> cluesByColumn = new LinkedHashMap<>();
        JSONArray firstHand = new JSONArray();
        JSONArray topics = new JSONArray();
        for (RadarNote n : notes) {
            switch (n.getKind()) {
                case Radar.NOTE_FIRST_HAND -> firstHand.add(json(n));
                case Radar.NOTE_TOPIC -> topics.add(json(n));
                default -> cluesByColumn.computeIfAbsent(StringUtils.defaultIfBlank(n.getColumnName(), "未分栏目"),
                        k -> new JSONArray()).add(json(n));
            }
        }
        JSONObject out = new JSONObject().fluentPut("week", week)
                .fluentPut("firstHand", firstHand)
                .fluentPut("cluesByColumn", cluesByColumn)
                .fluentPut("topics", topics)
                .fluentPut("openTopics", list(uid, Radar.NOTE_TOPIC, Radar.OPEN, null, null, 50).stream().map(RadarNotebookService::json).toList());
        out.put("firstHandDue", firstHand.isEmpty());
        if (firstHand.isEmpty()) {
            out.put("reminder", "本周还没有一手记录。花 20 分钟写一条脱敏记录：项目评审、复盘、预算审批、周会、客户原话、同行群或面试里听到的一件事。");
        }
        return out;
    }

    public boolean hasFirstHandThisWeek(String uid) {
        return mapper.selectCount(Wrappers.lambdaQuery(RadarNote.class)
                .eq(RadarNote::getUid, uid)
                .eq(RadarNote::getKind, Radar.NOTE_FIRST_HAND)
                .eq(RadarNote::getWeekKey, weekKey(today()))) > 0;
    }

    private RadarNote owned(String uid, Long id) {
        RadarNote n = id == null ? null : mapper.selectById(id);
        if (n == null || !StringUtils.equals(n.getUid(), uid)) {
            throw new IllegalArgumentException("记录不存在：" + id);
        }
        return n;
    }

    public static JSONObject json(RadarNote n) {
        return new JSONObject()
                .fluentPut("id", n.getId())
                .fluentPut("kind", n.getKind())
                .fluentPut("origin", n.getOrigin() == null ? null : Radar.label(Radar.FIRST_HAND_SOURCES, n.getOrigin()))
                .fluentPut("content", n.getContent())
                .fluentPut("audience", n.getAudience())
                .fluentPut("problem", n.getProblem())
                .fluentPut("column", n.getColumnName())
                .fluentPut("tier", n.getTier() == null ? null : Radar.label(Radar.TIER_LABELS, n.getTier()))
                .fluentPut("sourceUrl", n.getSourceUrl())
                .fluentPut("itemId", n.getItemId())
                .fluentPut("status", n.getStatus())
                .fluentPut("week", n.getWeekKey())
                .fluentPut("created", n.getCreateTime() == null ? null : n.getCreateTime().toLocalDate().toString());
    }

    static LocalDate today() {
        return LocalDate.now(SourceFetcher.ZONE);
    }

    static String weekKey(LocalDate d) {
        return String.format(Locale.ROOT, "%d-W%02d", d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }
}

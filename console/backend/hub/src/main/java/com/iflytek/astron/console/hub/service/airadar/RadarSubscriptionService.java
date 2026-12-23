package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.hub.entity.airadar.RadarSubscription;
import com.iflytek.astron.console.hub.mapper.airadar.RadarSubscriptionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Per-user radar settings. The first agent a user uses the radar with becomes the one that writes
 * the scheduled briefings; daily and weekly briefings are on by default and can be turned off.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RadarSubscriptionService {

    private static final int MAX_CUSTOM_SOURCES = 30;

    private final RadarSubscriptionMapper mapper;
    private final SourceFetcher fetcher;

    public RadarSubscription find(String uid) {
        return mapper.selectOne(Wrappers.lambdaQuery(RadarSubscription.class).eq(RadarSubscription::getUid, uid));
    }

    /** Creates the subscription on first use; remembers the agent when none is set. */
    public RadarSubscription ensure(String uid, Integer botId) {
        RadarSubscription s = find(uid);
        if (s == null) {
            s = new RadarSubscription();
            s.setUid(uid);
            s.setBotId(botId);
            s.setDailyEnabled(1);
            s.setWeeklyEnabled(1);
            s.setCreateTime(LocalDateTime.now(SourceFetcher.ZONE));
            s.setUpdateTime(s.getCreateTime());
            try {
                mapper.insert(s);
                log.info("AI radar subscription created, uid={}, botId={}", uid, botId);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                s = find(uid);
            }
        } else if (s.getBotId() == null && botId != null) {
            s.setBotId(botId);
            mapper.updateById(s);
        }
        return s;
    }

    public List<RadarSubscription> all() {
        return mapper.selectList(Wrappers.lambdaQuery(RadarSubscription.class).isNotNull(RadarSubscription::getBotId));
    }

    public record Settings(Boolean daily, Boolean weekly, String profile, String focus, Integer botId) {}

    public RadarSubscription update(String uid, Integer currentBotId, Settings in) {
        RadarSubscription s = ensure(uid, currentBotId);
        if (in.daily() != null) {
            s.setDailyEnabled(in.daily() ? 1 : 0);
        }
        if (in.weekly() != null) {
            s.setWeeklyEnabled(in.weekly() ? 1 : 0);
        }
        if (in.profile() != null) {
            s.setProfile(StringUtils.left(in.profile().trim(), 1000));
        }
        if (in.focus() != null) {
            s.setFocus(StringUtils.left(in.focus().trim(), 500));
        }
        if (in.botId() != null) {
            s.setBotId(in.botId());
        }
        s.setUpdateTime(LocalDateTime.now(SourceFetcher.ZONE));
        mapper.updateById(s);
        log.info("AI radar settings updated, uid={}, daily={}, weekly={}, botId={}", uid, s.getDailyEnabled(),
                s.getWeeklyEnabled(), s.getBotId());
        return s;
    }

    // ------------------------------------------------------------------ user-added feeds

    public List<SourceCatalog.Source> customSources(String uid) {
        RadarSubscription s = find(uid);
        return s == null ? List.of() : parse(s.getCustomSources());
    }

    /** Adds an RSS / Atom feed after reading it once (public addresses only). */
    public JSONObject addSource(String uid, Integer botId, String name, String url, String tier) {
        if (StringUtils.isBlank(url)) {
            throw new IllegalArgumentException("url 不能为空");
        }
        String t = Radar.SECOND.equalsIgnoreCase(tier) ? Radar.SECOND : Radar.THIRD;
        RadarSubscription s = ensure(uid, botId);
        List<SourceCatalog.Source> list = new ArrayList<>(parse(s.getCustomSources()));
        if (list.size() >= MAX_CUSTOM_SOURCES) {
            throw new IllegalArgumentException("最多 " + MAX_CUSTOM_SOURCES + " 个自定义订阅");
        }
        String id = "u_" + RadarCollector.hash(uid + "|" + url.trim()).substring(0, 10);
        if (list.stream().anyMatch(x -> x.id().equals(id))) {
            throw new IllegalArgumentException("这个订阅已经添加过");
        }
        SourceCatalog.Source src = new SourceCatalog.Source(id, StringUtils.left(StringUtils.defaultIfBlank(name, url), 60), t,
                Radar.CUSTOM, Radar.RSS, url.trim(), null, null, null, "用户添加");
        List<SourceFetcher.Fetched> sample = fetcher.customFeed(src);
        list.add(src);
        s.setCustomSources(JSON.toJSONString(list.stream().map(SourceCatalog.Source::toJson).toList()));
        s.setUpdateTime(LocalDateTime.now(SourceFetcher.ZONE));
        mapper.updateById(s);
        log.info("AI radar custom source added, uid={}, id={}, items={}", uid, id, sample.size());
        return src.toJson()
                .fluentPut("sampleItems", sample.size())
                .fluentPut("sample", sample.stream().limit(3).map(SourceFetcher.Fetched::title).toList());
    }

    public void removeSource(String uid, String id) {
        RadarSubscription s = find(uid);
        if (s == null) {
            throw new IllegalArgumentException("没有自定义订阅");
        }
        List<SourceCatalog.Source> list = new ArrayList<>(parse(s.getCustomSources()));
        if (!list.removeIf(x -> Objects.equals(x.id(), id))) {
            throw new IllegalArgumentException("订阅不存在：" + id);
        }
        s.setCustomSources(JSON.toJSONString(list.stream().map(SourceCatalog.Source::toJson).toList()));
        mapper.updateById(s);
    }

    private static List<SourceCatalog.Source> parse(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        List<SourceCatalog.Source> out = new ArrayList<>();
        JSONArray arr = JSON.parseArray(json);
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            out.add(new SourceCatalog.Source(o.getString("id"), o.getString("name"), o.getString("tier"), Radar.CUSTOM,
                    Radar.RSS, o.getString("url"), o.getString("lang"), null, null, o.getString("note")));
        }
        return out;
    }

    public static JSONObject json(RadarSubscription s) {
        if (s == null) {
            return new JSONObject().fluentPut("subscribed", false);
        }
        return new JSONObject()
                .fluentPut("subscribed", true)
                .fluentPut("botId", s.getBotId())
                .fluentPut("daily", !Objects.equals(s.getDailyEnabled(), 0))
                .fluentPut("weekly", !Objects.equals(s.getWeeklyEnabled(), 0))
                .fluentPut("profile", s.getProfile())
                .fluentPut("focus", s.getFocus())
                .fluentPut("customSources", parse(s.getCustomSources()).stream().map(SourceCatalog.Source::toJson).toList())
                .fluentPut("schedule", "每天 07:30 生成日报；每周日 20:00 整理选题库");
    }
}

package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.hub.entity.airadar.RadarItem;
import com.iflytek.astron.console.hub.entity.airadar.RadarSeen;
import com.iflytek.astron.console.hub.mapper.airadar.RadarItemMapper;
import com.iflytek.astron.console.hub.mapper.airadar.RadarSeenMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Collects every source in parallel into {@code ai_radar_item} (one row per URL; metrics such as
 * stars and upvotes are refreshed on each run), keeps each source's last status for the briefing's
 * coverage section, and answers the queries of the tools: what is new, what the user has not seen.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RadarCollector {

    private static final int SOURCE_TIMEOUT_SECONDS = 90;

    private final SourceFetcher fetcher;
    private final AiRadarProperties props;
    private final RadarItemMapper itemMapper;
    private final RadarSeenMapper seenMapper;

    private ExecutorService pool;
    /** Last outcome per source id. */
    private final Map<String, JSONObject> health = new ConcurrentHashMap<>();
    private volatile LocalDateTime lastRun;

    @PostConstruct
    void init() {
        AtomicInteger n = new AtomicInteger();
        pool = Executors.newFixedThreadPool(6, r -> {
            Thread t = new Thread(r, "ai-radar-fetch-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    public LocalDateTime lastRun() {
        return lastRun;
    }

    /** Collects the built-in sources (all, or {@code ids}) and the given user-added feeds. */
    public JSONObject collect(Collection<String> ids, List<SourceCatalog.Source> custom, String ownerUid) {
        long start = System.currentTimeMillis();
        List<SourceCatalog.Source> todo = new ArrayList<>(SourceCatalog.BUILT_IN.stream()
                .filter(s -> ids == null || ids.isEmpty() || ids.contains(s.id()))
                .toList());
        int builtIn = todo.size();
        if (custom != null) {
            todo.addAll(custom);
        }
        Map<String, CompletableFuture<JSONObject>> futures = new LinkedHashMap<>();
        for (int i = 0; i < todo.size(); i++) {
            SourceCatalog.Source s = todo.get(i);
            String owner = i >= builtIn ? ownerUid : null;
            futures.put(s.id(), CompletableFuture.supplyAsync(() -> collectOne(s, owner), pool));
        }
        JSONArray results = new JSONArray();
        int added = 0;
        int failed = 0;
        for (var e : futures.entrySet()) {
            JSONObject r;
            try {
                r = e.getValue().get(SOURCE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception ex) {
                e.getValue().cancel(true);
                r = status(e.getKey(), false, 0, 0, "超时或异常：" + ex.getClass().getSimpleName());
                health.put(e.getKey(), r);
            }
            added += r.getIntValue("added");
            failed += r.getBooleanValue("ok") ? 0 : 1;
            results.add(r);
        }
        lastRun = LocalDateTime.now(SourceFetcher.ZONE);
        log.info("AI radar collected, sources={}, added={}, failed={}, costMs={}", todo.size(), added, failed,
                System.currentTimeMillis() - start);
        return new JSONObject().fluentPut("sources", todo.size())
                .fluentPut("added", added)
                .fluentPut("failed", failed)
                .fluentPut("results", results)
                .fluentPut("at", lastRun.toString());
    }

    private JSONObject collectOne(SourceCatalog.Source s, String ownerUid) {
        long start = System.currentTimeMillis();
        try {
            List<SourceFetcher.Fetched> items = Radar.CUSTOM.equals(s.category()) ? fetcher.customFeed(s)
                    : fetcher.fetch(s, url -> exists(url));
            LocalDateTime now = LocalDateTime.now(SourceFetcher.ZONE);
            LocalDateTime oldest = now.minusDays(props.getMaxItemAgeDays());
            // First run of a source: undated entries are its back catalogue, not today's news.
            boolean baseline = itemMapper.selectCount(Wrappers.lambdaQuery(RadarItem.class)
                    .eq(RadarItem::getSourceId, s.id())) == 0;
            int added = 0;
            int kept = 0;
            for (SourceFetcher.Fetched f : items) {
                LocalDateTime when = f.publishedAt();
                JSONObject metrics = f.metrics();
                if (when == null) {
                    when = baseline ? now.minusDays(30) : now;
                    metrics = metrics == null ? new JSONObject() : metrics;
                    metrics.put("date", baseline ? "unknown" : "firstSeen");
                } else if (when.isAfter(now.plusMinutes(10))) {
                    // Some feeds label local time as GMT; never let an item sit in the future.
                    when = now;
                }
                if (when.isBefore(oldest) && !(baseline && f.publishedAt() == null)) {
                    continue;
                }
                kept++;
                if (upsert(s, new SourceFetcher.Fetched(f.title(), f.url(), f.summary(), f.author(), when, metrics), ownerUid)) {
                    added++;
                }
            }
            JSONObject r = status(s.id(), true, kept, added, null).fluentPut("costMs", System.currentTimeMillis() - start);
            health.put(s.id(), r);
            return r;
        } catch (RuntimeException e) {
            log.info("AI radar source failed, source={}, errorType={}, msg={}", s.id(), e.getClass().getSimpleName(),
                    e.getMessage());
            JSONObject r = status(s.id(), false, 0, 0, StringUtils.abbreviate(e.getMessage(), 200));
            health.put(s.id(), r);
            return r;
        }
    }

    private static JSONObject status(String id, boolean ok, int items, int added, String error) {
        return new JSONObject().fluentPut("source", id)
                .fluentPut("ok", ok)
                .fluentPut("items", items)
                .fluentPut("added", added)
                .fluentPut("error", error)
                .fluentPut("at", LocalDateTime.now(SourceFetcher.ZONE).toString());
    }

    /** @return {@code true} when the URL is new */
    private boolean upsert(SourceCatalog.Source s, SourceFetcher.Fetched f, String ownerUid) {
        String hash = hash(f.url());
        RadarItem existing = itemMapper.selectOne(Wrappers.lambdaQuery(RadarItem.class).eq(RadarItem::getUrlHash, hash));
        LocalDateTime now = LocalDateTime.now(SourceFetcher.ZONE);
        if (existing != null) {
            RadarItem patch = new RadarItem();
            patch.setId(existing.getId());
            patch.setMetrics(f.metrics() == null ? existing.getMetrics() : JSON.toJSONString(f.metrics()));
            patch.setFetchedAt(now);
            if (StringUtils.isNotBlank(f.summary()) && StringUtils.isBlank(existing.getSummary())) {
                patch.setSummary(f.summary());
            }
            itemMapper.updateById(patch);
            return false;
        }
        RadarItem item = new RadarItem();
        item.setSourceId(StringUtils.left(s.id(), 64));
        item.setSourceName(StringUtils.left(s.name(), 128));
        item.setTier(s.tier());
        item.setCategory(s.category());
        item.setOwnerUid(ownerUid);
        item.setUrl(StringUtils.left(f.url(), 1024));
        item.setUrlHash(hash);
        item.setTitle(StringUtils.left(StringUtils.defaultIfBlank(f.title(), f.url()), 500));
        item.setSummary(f.summary());
        item.setAuthor(StringUtils.left(f.author(), 255));
        item.setLang(s.lang());
        item.setMetrics(f.metrics() == null ? null : StringUtils.left(JSON.toJSONString(f.metrics()), 1000));
        item.setPublishedAt(f.publishedAt());
        item.setFetchedAt(now);
        try {
            itemMapper.insert(item);
            return true;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return false;
        }
    }

    private boolean exists(String url) {
        return itemMapper.selectCount(Wrappers.lambdaQuery(RadarItem.class).eq(RadarItem::getUrlHash, hash(url))) > 0;
    }

    // ------------------------------------------------------------------ queries

    /** Query of {@code ai_radar_feed latest}. */
    public record Query(String uid, List<String> categories, String tier, int sinceHours, String keyword,
            boolean unseenOnly, int limit) {}

    public List<RadarItem> latest(Query q) {
        LocalDateTime since = LocalDateTime.now(SourceFetcher.ZONE).minusHours(Math.max(1, q.sinceHours()));
        var w = Wrappers.lambdaQuery(RadarItem.class)
                .ge(RadarItem::getPublishedAt, since)
                .and(x -> x.isNull(RadarItem::getOwnerUid).or().eq(RadarItem::getOwnerUid, q.uid()));
        if (q.categories() != null && !q.categories().isEmpty()) {
            w.in(RadarItem::getCategory, q.categories());
        }
        if (StringUtils.isNotBlank(q.tier())) {
            w.eq(RadarItem::getTier, q.tier());
        }
        if (StringUtils.isNotBlank(q.keyword())) {
            String k = q.keyword().trim();
            w.and(x -> x.like(RadarItem::getTitle, k).or().like(RadarItem::getSummary, k));
        }
        if (q.unseenOnly() && StringUtils.isNotBlank(q.uid())) {
            // {0} is bound as a parameter by MyBatis-Plus.
            w.apply("id not in (select item_id from ai_radar_seen where uid = {0})", q.uid());
        }
        w.orderByDesc(RadarItem::getPublishedAt).last("limit " + Math.max(1, Math.min(q.limit(), 80)));
        return itemMapper.selectList(w);
    }

    public RadarItem item(Long id) {
        RadarItem i = id == null ? null : itemMapper.selectById(id);
        if (i == null) {
            throw new IllegalArgumentException("条目不存在：" + id);
        }
        return i;
    }

    /** Counts per category since {@code sinceHours}: how much there is to read. */
    public JSONObject counts(String uid, int sinceHours) {
        LocalDateTime since = LocalDateTime.now(SourceFetcher.ZONE).minusHours(Math.max(1, sinceHours));
        JSONObject out = new JSONObject();
        for (String cat : Radar.CATEGORY_LABELS.keySet()) {
            long n = itemMapper.selectCount(Wrappers.lambdaQuery(RadarItem.class)
                    .eq(RadarItem::getCategory, cat)
                    .ge(RadarItem::getPublishedAt, since)
                    .and(x -> x.isNull(RadarItem::getOwnerUid).or().eq(RadarItem::getOwnerUid, uid)));
            if (n > 0) {
                out.put(Radar.label(Radar.CATEGORY_LABELS, cat), n);
            }
        }
        return out;
    }

    public int markSeen(String uid, Collection<Long> itemIds, LocalDate day) {
        Set<Long> ids = new HashSet<>(itemIds);
        int n = 0;
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            RadarSeen s = new RadarSeen();
            s.setUid(uid);
            s.setItemId(id);
            s.setBriefDate(day);
            try {
                seenMapper.insert(s);
                n++;
            } catch (org.springframework.dao.DuplicateKeyException ignored) {
                // already seen
            }
        }
        return n;
    }

    /** Last outcome of every source, for the coverage section. */
    public JSONArray health(List<SourceCatalog.Source> custom) {
        JSONArray out = new JSONArray();
        List<SourceCatalog.Source> all = new ArrayList<>(SourceCatalog.BUILT_IN);
        if (custom != null) {
            all.addAll(custom);
        }
        for (SourceCatalog.Source s : all) {
            JSONObject h = health.get(s.id());
            out.add(s.toJson()
                    .fluentPut("lastOk", h == null ? null : h.getBoolean("ok"))
                    .fluentPut("lastItems", h == null ? null : h.getInteger("items"))
                    .fluentPut("lastError", h == null ? null : h.getString("error"))
                    .fluentPut("lastAt", h == null ? null : h.getString("at")));
        }
        return out;
    }

    /** Deletes items and seen marks past the retention period. */
    public int purge() {
        LocalDateTime before = LocalDateTime.now(SourceFetcher.ZONE).minusDays(props.getRetentionDays());
        int n = itemMapper.delete(Wrappers.lambdaQuery(RadarItem.class).lt(RadarItem::getFetchedAt, before));
        seenMapper.delete(Wrappers.lambdaQuery(RadarSeen.class).lt(RadarSeen::getBriefDate, before.toLocalDate()));
        return n;
    }

    public static JSONObject itemJson(RadarItem i) {
        JSONObject o = new JSONObject()
                .fluentPut("id", i.getId())
                .fluentPut("title", i.getTitle())
                .fluentPut("url", i.getUrl())
                .fluentPut("source", i.getSourceName())
                .fluentPut("tier", Radar.label(Radar.TIER_LABELS, i.getTier()))
                .fluentPut("category", Radar.label(Radar.CATEGORY_LABELS, i.getCategory()))
                .fluentPut("published", i.getPublishedAt() == null ? null : i.getPublishedAt().toString().replace('T', ' '))
                .fluentPut("author", i.getAuthor())
                .fluentPut("summary", i.getSummary());
        if (StringUtils.isNotBlank(i.getMetrics())) {
            o.put("metrics", JSON.parseObject(i.getMetrics()));
        }
        return o;
    }

    static String hash(String url) {
        try {
            String norm = StringUtils.removeEnd(url.trim(), "/");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(norm.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

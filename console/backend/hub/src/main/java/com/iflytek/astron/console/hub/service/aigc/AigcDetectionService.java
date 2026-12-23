package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionFinding;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionRecord;
import com.iflytek.astron.console.hub.mapper.aigc.AigcDetectionFindingMapper;
import com.iflytek.astron.console.hub.mapper.aigc.AigcDetectionRecordMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The unified detection gateway behind every entry (chat tools, console, open API, batch):
 * registers a file as a record, runs the detectors of one or all dimensions in parallel, stores
 * each finding, and computes the three-level verdict with {@link AigcVerdictPolicy}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcDetectionService {

    public static final Set<String> ALL_DIMENSIONS = Set.of(Aigc.MARK, Aigc.FACE_SWAP, Aigc.GENERATION);
    /** Upper bound for one detector (Alibaba Cloud video polling is the slowest). */
    private static final long DETECTOR_TIMEOUT_MS = 150_000;
    private static final int MEDIA_CACHE_ENTRIES = 6;

    private final AigcProperties props;
    private final AigcMediaService mediaService;
    private final AigcQuotaService quotaService;
    private final List<AigcDetector> detectors;
    private final AigcDetectionRecordMapper recordMapper;
    private final AigcDetectionFindingMapper findingMapper;

    private ExecutorService pool;
    /** Recently examined files by record id, so the experts of one turn do not re-read storage. */
    private final Map<Long, MediaFile> mediaCache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, MediaFile> eldest) {
            return size() > MEDIA_CACHE_ENTRIES;
        }
    };

    @PostConstruct
    void init() {
        AtomicInteger n = new AtomicInteger();
        int threads = Math.max(2, props.getWorkerThreads());
        pool = new ThreadPoolExecutor(threads, threads * 2, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(500), r -> {
            Thread t = new Thread(r, "aigc-detector-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    /** Where a file comes from and who pays for the check. */
    @Builder
    public record Source(String uid, String channel, String url, byte[] bytes, String fileName, Integer botId,
            Long apiKeyId, String taskId, String dataId, String quotaOwner, int quotaLimit) {}

    // ------------------------------------------------------------------ open / run / conclude

    /**
     * Loads and preserves the file and creates its record. In chat and console the same user's same
     * file within 24 hours reuses the earlier record (and its findings) instead of paying again.
     */
    public AigcDetectionRecord open(Source src) {
        MediaFile media = src.bytes() != null ? mediaService.fromBytes(src.bytes(), src.fileName())
                : mediaService.load(src.url(), src.fileName());
        boolean interactive = AigcDetectionRecord.CHANNEL_CHAT.equals(src.channel())
                || AigcDetectionRecord.CHANNEL_CONSOLE.equals(src.channel());
        if (interactive) {
            AigcDetectionRecord previous = recordMapper.selectOne(Wrappers.lambdaQuery(AigcDetectionRecord.class)
                    .eq(AigcDetectionRecord::getUid, src.uid())
                    .eq(AigcDetectionRecord::getSha256, media.sha256())
                    .ne(AigcDetectionRecord::getStatus, AigcDetectionRecord.FAILED)
                    .ge(AigcDetectionRecord::getCreateTime, LocalDateTime.now().minusHours(24))
                    .orderByDesc(AigcDetectionRecord::getId)
                    .last("limit 1"));
            if (previous != null) {
                cache(previous.getId(), media);
                log.info("AIGC record reused, recordId={}, uid={}, sha256={}", previous.getId(), src.uid(), media.sha256());
                return previous;
            }
        }
        if (StringUtils.isNotBlank(src.quotaOwner())) {
            quotaService.consume(src.quotaOwner(), src.quotaLimit(), media.sha256());
        }
        AigcDetectionRecord r = new AigcDetectionRecord();
        fill(r, src, media);
        r.setCreateTime(LocalDateTime.now());
        recordMapper.insert(r);
        cache(r.getId(), media);
        log.info("AIGC record opened, recordId={}, uid={}, channel={}, media={}, bytes={}, sha256={}", r.getId(), src.uid(),
                src.channel(), media.mediaType(), media.size(), media.sha256());
        return r;
    }

    /** A batch item waiting for its turn: the record exists before the file is fetched. */
    public AigcDetectionRecord placeholder(Source src) {
        AigcDetectionRecord r = new AigcDetectionRecord();
        r.setUid(src.uid());
        r.setChannel(src.channel());
        r.setApiKeyId(src.apiKeyId());
        r.setTaskId(src.taskId());
        r.setDataId(StringUtils.left(src.dataId(), 128));
        r.setSourceUrl(StringUtils.left(src.url(), 2048));
        r.setFileName(StringUtils.left(src.fileName(), 255));
        r.setStatus(AigcDetectionRecord.PENDING);
        r.setCreateTime(LocalDateTime.now());
        r.setUpdateTime(LocalDateTime.now());
        recordMapper.insert(r);
        return r;
    }

    /** Fetches the file of a placeholder record, then runs every dimension and concludes. */
    public void processPlaceholder(Long recordId, Source src) {
        AigcDetectionRecord r = owned(recordId, src.uid());
        MediaFile media = mediaService.load(src.url(), src.fileName());
        if (StringUtils.isNotBlank(src.quotaOwner())) {
            quotaService.consume(src.quotaOwner(), src.quotaLimit(), media.sha256());
        }
        fill(r, src, media);
        recordMapper.updateById(r);
        cache(r.getId(), media);
        run(recordId, src.uid(), ALL_DIMENSIONS, false);
        conclude(recordId, src.uid());
    }

    private void fill(AigcDetectionRecord r, Source src, MediaFile media) {
        r.setUid(src.uid());
        r.setChannel(src.channel());
        r.setApiKeyId(src.apiKeyId());
        r.setTaskId(src.taskId());
        r.setDataId(StringUtils.left(src.dataId(), 128));
        r.setBotId(src.botId());
        r.setSourceUrl(StringUtils.left(src.url(), 2048));
        r.setFileName(media.fileName());
        r.setMediaType(media.mediaType());
        r.setMime(media.mime());
        r.setFileSize(media.size());
        r.setSha256(media.sha256());
        r.setEvidenceKey(mediaService.preserve(media));
        r.setMediaInfo(JSON.toJSONString(mediaInfo(media)));
        r.setStatus(AigcDetectionRecord.RUNNING);
        r.setUpdateTime(LocalDateTime.now());
    }

    /**
     * Runs the detectors of {@code dims} on a record. Detectors that already answered are skipped
     * unless {@code force}; detectors that failed or timed out run again.
     *
     * @return the latest finding of every detector in {@code dims}
     */
    public List<DetectorResult> run(Long recordId, String uid, Collection<String> dims, boolean force) {
        AigcDetectionRecord record = owned(recordId, uid);
        MediaFile media = media(record);
        Map<String, DetectorResult> latest = latestFindings(recordId);
        List<AigcDetector> todo = detectors.stream()
                .filter(d -> d.dimensions().stream().anyMatch(dims::contains))
                .filter(d -> force || needsRun(d, latest))
                .sorted(Comparator.comparingInt(AigcDetector::order))
                .toList();
        long start = System.currentTimeMillis();
        List<CompletableFuture<List<DetectorResult>>> futures = new ArrayList<>();
        for (AigcDetector d : todo) {
            futures.add(CompletableFuture.supplyAsync(() -> timed(d, media), pool));
        }
        for (int i = 0; i < todo.size(); i++) {
            AigcDetector d = todo.get(i);
            List<DetectorResult> results;
            try {
                long left = Math.max(1000, DETECTOR_TIMEOUT_MS - (System.currentTimeMillis() - start));
                results = futures.get(i).get(left, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                futures.get(i).cancel(true);
                results = timeoutResults(d);
            } catch (Exception e) {
                results = List.of(DetectorResult.error(d.getClass().getSimpleName(), d.getClass().getSimpleName(),
                        d.dimensions().getFirst(), "检测异常：" + e.getClass().getSimpleName()));
            }
            for (DetectorResult r : results) {
                save(recordId, r);
                latest.put(r.detector(), r);
            }
        }
        log.info("AIGC detectors run, recordId={}, dims={}, detectors={}, costMs={}", recordId, dims, todo.size(),
                System.currentTimeMillis() - start);
        return latest.values().stream().filter(r -> dims.contains(r.dimension())).toList();
    }

    /** Computes the verdict from the latest finding of each detector and stores it on the record. */
    public AigcVerdictPolicy.Verdict conclude(Long recordId, String uid) {
        AigcDetectionRecord record = owned(recordId, uid);
        List<DetectorResult> findings = new ArrayList<>(latestFindings(recordId).values());
        AigcVerdictPolicy.Verdict v = AigcVerdictPolicy.decide(findings);
        record.setVerdict(v.verdict());
        record.setConfidence(v.confidence());
        record.setVerdictDetail(JSON.toJSONString(v.toJson()));
        record.setStatus(AigcDetectionRecord.DONE);
        record.setUpdateTime(LocalDateTime.now());
        recordMapper.updateById(record);
        log.info("AIGC verdict, recordId={}, verdict={}, confidence={}, findings={}", recordId, v.verdict(),
                v.confidence(), findings.size());
        return v;
    }

    /**
     * Open, run every dimension and conclude: the path of the API, batch tasks and quick chat checks.
     */
    public JSONObject detectAll(Source src) {
        AigcDetectionRecord record = open(src);
        run(record.getId(), src.uid(), ALL_DIMENSIONS, false);
        conclude(record.getId(), src.uid());
        return view(record.getId(), src.uid(), false);
    }

    public void markFailed(Long recordId, String error) {
        AigcDetectionRecord r = recordMapper.selectById(recordId);
        if (r != null) {
            r.setStatus(AigcDetectionRecord.FAILED);
            r.setError(StringUtils.left(error, 1000));
            r.setUpdateTime(LocalDateTime.now());
            recordMapper.updateById(r);
        }
    }

    // ------------------------------------------------------------------ reads

    public AigcDetectionRecord owned(Long recordId, String uid) {
        if (recordId == null) {
            throw new IllegalArgumentException("缺少 recordId");
        }
        AigcDetectionRecord r = recordMapper.selectById(recordId);
        if (r == null || !StringUtils.equals(r.getUid(), uid)) {
            throw new IllegalArgumentException("检测记录不存在：" + recordId);
        }
        return r;
    }

    public List<AigcDetectionRecord> list(String uid, int limit) {
        return recordMapper.selectList(Wrappers.lambdaQuery(AigcDetectionRecord.class)
                .eq(AigcDetectionRecord::getUid, uid)
                .orderByDesc(AigcDetectionRecord::getId)
                .last("limit " + Math.max(1, Math.min(limit, 100))));
    }

    public Map<String, DetectorResult> latestFindings(Long recordId) {
        List<AigcDetectionFinding> rows = findingMapper.selectList(Wrappers.lambdaQuery(AigcDetectionFinding.class)
                .eq(AigcDetectionFinding::getRecordId, recordId)
                .orderByAsc(AigcDetectionFinding::getId));
        Map<String, DetectorResult> out = new LinkedHashMap<>();
        for (AigcDetectionFinding f : rows) {
            out.put(f.getDetector(), new DetectorResult(f.getDetector(), labelOf(f), f.getDimension(), f.getStatus(),
                    f.getScore() == null ? null : f.getScore().doubleValue(), f.getSummary(),
                    StringUtils.isBlank(f.getEvidence()) ? new JSONObject() : JSON.parseObject(f.getEvidence()),
                    f.getDetectorVersion()));
        }
        return out;
    }

    /** Record, findings and verdict as returned to tools and API callers. */
    public JSONObject view(Long recordId, String uid, boolean withEvidence) {
        AigcDetectionRecord r = owned(recordId, uid);
        JSONObject out = recordJson(r);
        JSONArray findings = new JSONArray();
        for (DetectorResult f : latestFindings(recordId).values()) {
            findings.add(findingJson(f, withEvidence));
        }
        out.put("findings", findings);
        if (StringUtils.isNotBlank(r.getVerdictDetail())) {
            out.put("verdictDetail", JSON.parseObject(r.getVerdictDetail()));
        }
        return out;
    }

    public JSONObject recordJson(AigcDetectionRecord r) {
        return new JSONObject()
                .fluentPut("recordId", r.getId())
                .fluentPut("status", r.getStatus())
                .fluentPut("channel", r.getChannel())
                .fluentPut("taskId", r.getTaskId())
                .fluentPut("dataId", r.getDataId())
                .fluentPut("fileName", r.getFileName())
                .fluentPut("mediaType", r.getMediaType())
                .fluentPut("fileSize", r.getFileSize())
                .fluentPut("sha256", r.getSha256())
                .fluentPut("mediaInfo", StringUtils.isBlank(r.getMediaInfo()) ? null : JSON.parseObject(r.getMediaInfo()))
                .fluentPut("verdict", r.getVerdict())
                .fluentPut("verdictLabel", Aigc.label(Aigc.VERDICT_LABELS, r.getVerdict()))
                .fluentPut("confidence", r.getConfidence())
                .fluentPut("reportUrl", r.getReportUrl())
                .fluentPut("reviewLabel", r.getReviewLabel())
                .fluentPut("error", r.getError())
                .fluentPut("createTime", r.getCreateTime() == null ? null : r.getCreateTime().toString());
    }

    public static JSONObject findingJson(DetectorResult f, boolean withEvidence) {
        JSONObject o = new JSONObject()
                .fluentPut("detector", f.detector())
                .fluentPut("label", f.label())
                .fluentPut("dimension", f.dimension())
                .fluentPut("dimensionLabel", Aigc.DIMENSION_LABELS.get(f.dimension()))
                .fluentPut("status", f.status())
                .fluentPut("statusLabel", Aigc.label(Aigc.STATUS_LABELS, f.status()))
                .fluentPut("score", f.score())
                .fluentPut("summary", f.summary());
        if (withEvidence) {
            o.put("evidence", f.evidence());
            o.put("version", f.version());
        }
        return o;
    }

    /** Which detectors exist and whether each is connected. */
    public JSONArray capabilities() {
        JSONArray out = new JSONArray();
        detectors.stream().sorted(Comparator.comparingInt(AigcDetector::order)).forEach(d -> out.addAll(d.describe()));
        return out;
    }

    /** Human review result, kept as a labelled sample for updating the generation detectors. */
    public AigcDetectionRecord review(Long recordId, String uid, String label, String generator, String note) {
        if (!Set.of("AI", "REAL", "UNSURE").contains(label)) {
            throw new IllegalArgumentException("label 只能是 AI / REAL / UNSURE");
        }
        AigcDetectionRecord r = owned(recordId, uid);
        r.setReviewLabel(label);
        r.setReviewGenerator(StringUtils.left(generator, 64));
        r.setReviewNote(StringUtils.left(note, 1000));
        r.setReviewer(uid);
        r.setReviewTime(LocalDateTime.now());
        r.setUpdateTime(LocalDateTime.now());
        recordMapper.updateById(r);
        log.info("AIGC record reviewed, recordId={}, label={}, generator={}", recordId, label, generator);
        return r;
    }

    public List<AigcDetectionRecord> reviewedSamples(String uid, int limit) {
        return recordMapper.selectList(Wrappers.lambdaQuery(AigcDetectionRecord.class)
                .eq(AigcDetectionRecord::getUid, uid)
                .isNotNull(AigcDetectionRecord::getReviewLabel)
                .orderByDesc(AigcDetectionRecord::getReviewTime)
                .last("limit " + Math.max(1, Math.min(limit, 5000))));
    }

    public byte[] evidenceBytes(AigcDetectionRecord r) {
        return media(r).bytes();
    }

    public String evidenceUrl(AigcDetectionRecord r) {
        return StringUtils.isBlank(r.getEvidenceKey()) ? null : mediaService.urlOf(r.getEvidenceKey());
    }

    // ------------------------------------------------------------------ internals

    private List<DetectorResult> timed(AigcDetector d, MediaFile media) {
        long start = System.currentTimeMillis();
        List<DetectorResult> results = d.detect(media);
        long cost = System.currentTimeMillis() - start;
        List<DetectorResult> out = new ArrayList<>();
        for (DetectorResult r : results) {
            out.add(r);
            r.evidence().put("costMs", cost);
        }
        return out;
    }

    /** A detector needs to run when any of its findings is missing or did not produce an answer. */
    private static boolean needsRun(AigcDetector d, Map<String, DetectorResult> latest) {
        List<JSONObject> described = d.describe();
        if (described.isEmpty()) {
            return true;
        }
        for (JSONObject item : described) {
            DetectorResult r = latest.get(item.getString("detector"));
            if (r == null || Aigc.ERROR.equals(r.status())) {
                return true;
            }
            if (Aigc.UNAVAILABLE.equals(r.status()) && item.getBooleanValue("connected")) {
                return true;
            }
        }
        return false;
    }

    private static List<DetectorResult> timeoutResults(AigcDetector d) {
        List<DetectorResult> out = new ArrayList<>();
        for (JSONObject item : d.describe()) {
            out.add(DetectorResult.error(item.getString("detector"), item.getString("label"), item.getString("dimension"),
                    "检测超时（" + DETECTOR_TIMEOUT_MS / 1000 + " 秒），可稍后重新检测。"));
        }
        return out;
    }

    private void save(Long recordId, DetectorResult r) {
        AigcDetectionFinding f = new AigcDetectionFinding();
        f.setRecordId(recordId);
        f.setDetector(StringUtils.left(r.detector(), 32));
        f.setDimension(r.dimension());
        f.setStatus(r.status());
        f.setScore(r.score() == null ? null : BigDecimal.valueOf(r.score()).setScale(4, RoundingMode.HALF_UP));
        f.setSummary(StringUtils.left(r.summary(), 1000));
        JSONObject evidence = r.evidence() == null ? new JSONObject() : r.evidence();
        evidence.put("label", r.label());
        f.setEvidence(JSON.toJSONString(evidence));
        f.setDetectorVersion(StringUtils.left(r.version(), 64));
        f.setCostMs(evidence.getInteger("costMs"));
        f.setCreateTime(LocalDateTime.now());
        findingMapper.insert(f);
    }

    private static String labelOf(AigcDetectionFinding f) {
        try {
            String label = JSON.parseObject(f.getEvidence()).getString("label");
            return StringUtils.defaultIfBlank(label, f.getDetector());
        } catch (Exception e) {
            return f.getDetector();
        }
    }

    private MediaFile media(AigcDetectionRecord r) {
        synchronized (mediaCache) {
            MediaFile cached = mediaCache.get(r.getId());
            if (cached != null) {
                return cached;
            }
        }
        byte[] bytes = mediaService.readEvidence(r.getEvidenceKey());
        String ext = StringUtils.substringAfterLast(r.getEvidenceKey(), ".");
        JSONObject info = StringUtils.isBlank(r.getMediaInfo()) ? new JSONObject() : JSON.parseObject(r.getMediaInfo());
        MediaFile media = new MediaFile(r.getFileName(), r.getMediaType(), r.getMime(), ext, bytes, r.getSha256(), info);
        cache(r.getId(), media);
        return media;
    }

    private void cache(Long recordId, MediaFile media) {
        synchronized (mediaCache) {
            mediaCache.put(recordId, media);
        }
    }

    private static JSONObject mediaInfo(MediaFile media) {
        JSONObject info = media.info() == null ? new JSONObject() : new JSONObject(media.info());
        // Container tags feed the metadata detector; drop them only when unusually large.
        if (JSON.toJSONString(info).length() > 30_000) {
            info.remove("streamTags");
        }
        if (JSON.toJSONString(info).length() > 30_000) {
            info.remove("tags");
        }
        return info;
    }
}

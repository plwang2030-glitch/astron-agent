package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionRecord;
import com.iflytek.astron.console.hub.entity.aigc.AigcDetectionTask;
import com.iflytek.astron.console.hub.mapper.aigc.AigcDetectionRecordMapper;
import com.iflytek.astron.console.hub.mapper.aigc.AigcDetectionTaskMapper;
import com.iflytek.astron.console.toolkit.util.ssrf.SsrfValidators;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Batch detection for audit teams: a task of up to {@code maxBatchItems} URLs is stored as one
 * placeholder record per item, processed in the background, and when every item has finished the
 * results are POSTed to the callback URL, signed with the API key's callback secret:
 *
 * <pre>
 * X-Aigc-Timestamp: 1767225600
 * X-Aigc-Signature: sha256=hex(HMAC-SHA256(callbackSecret, timestamp + "." + body))
 * </pre>
 *
 * Failed callbacks are retried (10 s, 60 s, ...) up to {@code callback.maxAttempts}. Tasks left
 * running by a restart are resumed at startup.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcTaskService {

    private static final long[] RETRY_DELAYS_SECONDS = {10, 60, 300, 900};

    private final AigcProperties props;
    private final AigcDetectionService detectionService;
    private final AigcApiKeyService apiKeyService;
    private final AigcDetectionTaskMapper taskMapper;
    private final AigcDetectionRecordMapper recordMapper;

    private ThreadPoolExecutor workers;
    private ScheduledExecutorService scheduler;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** One file of a batch. */
    public record Item(String url, String dataId, String fileName) {}

    @PostConstruct
    void init() {
        AtomicInteger n = new AtomicInteger();
        int threads = Math.max(1, props.getWorkerThreads() / 2);
        workers = new ThreadPoolExecutor(threads, threads, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "aigc-batch-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "aigc-callback");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        workers.shutdownNow();
        scheduler.shutdownNow();
    }

    public JSONObject submit(String uid, Long apiKeyId, List<Item> items, String callbackUrl) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("items 不能为空");
        }
        if (items.size() > props.getMaxBatchItems()) {
            throw new IllegalArgumentException("单个任务最多 " + props.getMaxBatchItems() + " 个文件");
        }
        for (Item item : items) {
            if (item == null || StringUtils.isBlank(item.url())) {
                throw new IllegalArgumentException("每个 item 都需要 url");
            }
        }
        if (StringUtils.isNotBlank(callbackUrl)) {
            if (apiKeyId == null) {
                throw new IllegalArgumentException("回调通知需要通过 API Key 提交任务（回调用该 Key 的密钥签名）");
            }
            checkCallbackUrl(callbackUrl);
        }
        String taskId = "t_" + UUID.randomUUID().toString().replace("-", "");
        AigcDetectionTask task = new AigcDetectionTask();
        task.setTaskId(taskId);
        task.setUid(uid);
        task.setApiKeyId(apiKeyId);
        task.setTotal(items.size());
        task.setFinished(0);
        task.setStatus(AigcDetectionTask.RUNNING);
        task.setCallbackUrl(StringUtils.trimToNull(callbackUrl));
        task.setCallbackStatus(StringUtils.isBlank(callbackUrl) ? null : AigcDetectionTask.CALLBACK_PENDING);
        task.setCallbackAttempts(0);
        task.setCreateTime(LocalDateTime.now());
        task.setUpdateTime(LocalDateTime.now());
        taskMapper.insert(task);
        String channel = apiKeyId == null ? AigcDetectionRecord.CHANNEL_CONSOLE : AigcDetectionRecord.CHANNEL_BATCH;
        for (Item item : items) {
            AigcDetectionRecord r = detectionService.placeholder(source(uid, apiKeyId, channel, taskId, item));
            enqueue(task, r.getId(), item);
        }
        log.info("AIGC batch task submitted, taskId={}, uid={}, apiKeyId={}, items={}, callback={}", taskId, uid, apiKeyId,
                items.size(), task.getCallbackUrl() != null);
        return new JSONObject().fluentPut("taskId", taskId).fluentPut("total", items.size()).fluentPut("status", task.getStatus());
    }

    public JSONObject view(String uid, String taskId) {
        AigcDetectionTask task = owned(uid, taskId);
        JSONArray results = new JSONArray();
        for (AigcDetectionRecord r : records(taskId)) {
            results.add(resultJson(r));
        }
        return taskJson(task).fluentPut("results", results);
    }

    public JSONArray list(String uid, int limit) {
        JSONArray out = new JSONArray();
        taskMapper.selectList(Wrappers.lambdaQuery(AigcDetectionTask.class)
                .eq(AigcDetectionTask::getUid, uid)
                .orderByDesc(AigcDetectionTask::getId)
                .last("limit " + Math.max(1, Math.min(limit, 100))))
                .forEach(t -> out.add(taskJson(t)));
        return out;
    }

    /**
     * Resumes tasks interrupted by a restart (items still PENDING / RUNNING, callbacks not yet sent).
     */
    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        try {
            List<AigcDetectionTask> running = taskMapper.selectList(Wrappers.lambdaQuery(AigcDetectionTask.class)
                    .eq(AigcDetectionTask::getStatus, AigcDetectionTask.RUNNING)
                    .ge(AigcDetectionTask::getCreateTime, LocalDateTime.now().minusDays(2)));
            for (AigcDetectionTask task : running) {
                int resumed = 0;
                for (AigcDetectionRecord r : records(task.getTaskId())) {
                    if (AigcDetectionRecord.PENDING.equals(r.getStatus()) || AigcDetectionRecord.RUNNING.equals(r.getStatus())) {
                        enqueue(task, r.getId(), new Item(r.getSourceUrl(), r.getDataId(), r.getFileName()));
                        resumed++;
                    }
                }
                if (resumed == 0) {
                    finishIfDone(task.getTaskId());
                }
                log.info("AIGC batch task resumed, taskId={}, items={}", task.getTaskId(), resumed);
            }
            List<AigcDetectionTask> unsent = taskMapper.selectList(Wrappers.lambdaQuery(AigcDetectionTask.class)
                    .eq(AigcDetectionTask::getStatus, AigcDetectionTask.DONE)
                    .eq(AigcDetectionTask::getCallbackStatus, AigcDetectionTask.CALLBACK_PENDING)
                    .ge(AigcDetectionTask::getCreateTime, LocalDateTime.now().minusDays(2)));
            unsent.forEach(t -> scheduler.schedule(() -> sendCallback(t.getTaskId()), 5, TimeUnit.SECONDS));
        } catch (RuntimeException e) {
            log.warn("AIGC batch resume skipped, errorType={}, msg={}", e.getClass().getSimpleName(), e.getMessage());
        }
    }

    // ------------------------------------------------------------------ processing

    private void enqueue(AigcDetectionTask task, Long recordId, Item item) {
        String channel = task.getApiKeyId() == null ? AigcDetectionRecord.CHANNEL_CONSOLE : AigcDetectionRecord.CHANNEL_BATCH;
        AigcDetectionService.Source src = source(task.getUid(), task.getApiKeyId(), channel, task.getTaskId(), item);
        workers.execute(() -> {
            long start = System.currentTimeMillis();
            try {
                detectionService.processPlaceholder(recordId, src);
            } catch (IllegalArgumentException e) {
                detectionService.markFailed(recordId, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("AIGC batch item failed, taskId={}, recordId={}, errorType={}, msg={}", task.getTaskId(), recordId,
                        e.getClass().getSimpleName(), e.getMessage());
                detectionService.markFailed(recordId, "检测失败：" + e.getClass().getSimpleName());
            } finally {
                taskMapper.update(null, Wrappers.lambdaUpdate(AigcDetectionTask.class)
                        .eq(AigcDetectionTask::getTaskId, task.getTaskId())
                        .setSql("finished = finished + 1"));
                log.info("AIGC batch item done, taskId={}, recordId={}, costMs={}", task.getTaskId(), recordId,
                        System.currentTimeMillis() - start);
                finishIfDone(task.getTaskId());
            }
        });
    }

    private synchronized void finishIfDone(String taskId) {
        AigcDetectionTask task = taskMapper.selectOne(Wrappers.lambdaQuery(AigcDetectionTask.class)
                .eq(AigcDetectionTask::getTaskId, taskId));
        if (task == null || AigcDetectionTask.DONE.equals(task.getStatus())) {
            return;
        }
        long open = recordMapper.selectCount(Wrappers.lambdaQuery(AigcDetectionRecord.class)
                .eq(AigcDetectionRecord::getTaskId, taskId)
                .in(AigcDetectionRecord::getStatus, AigcDetectionRecord.PENDING, AigcDetectionRecord.RUNNING));
        if (open > 0) {
            return;
        }
        task.setStatus(AigcDetectionTask.DONE);
        task.setFinished(task.getTotal());
        task.setUpdateTime(LocalDateTime.now());
        taskMapper.updateById(task);
        log.info("AIGC batch task done, taskId={}, total={}", taskId, task.getTotal());
        if (task.getCallbackUrl() != null) {
            scheduler.execute(() -> sendCallback(taskId));
        }
    }

    private void sendCallback(String taskId) {
        AigcDetectionTask task = taskMapper.selectOne(Wrappers.lambdaQuery(AigcDetectionTask.class)
                .eq(AigcDetectionTask::getTaskId, taskId));
        if (task == null || task.getCallbackUrl() == null || AigcDetectionTask.CALLBACK_SENT.equals(task.getCallbackStatus())) {
            return;
        }
        AigcApiKeyService.Principal key = apiKeyService.principalOf(task.getApiKeyId());
        int attempt = (task.getCallbackAttempts() == null ? 0 : task.getCallbackAttempts()) + 1;
        String error = null;
        try {
            checkCallbackUrl(task.getCallbackUrl());
            JSONObject payload = view(task.getUid(), taskId).fluentPut("event", "aigc.task.completed");
            String body = JSON.toJSONString(payload);
            String ts = String.valueOf(System.currentTimeMillis() / 1000);
            HttpRequest req = HttpRequest.newBuilder(URI.create(task.getCallbackUrl()))
                    .timeout(Duration.ofSeconds(props.getCallback().getTimeoutSeconds()))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Aigc-Task-Id", taskId)
                    .header("X-Aigc-Timestamp", ts)
                    .header("X-Aigc-Signature", "sha256=" + sign(key == null ? "" : key.callbackSecret(), ts + "." + body))
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                error = "HTTP " + resp.statusCode();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error = "interrupted";
        } catch (Exception e) {
            error = e.getClass().getSimpleName() + ": " + StringUtils.abbreviate(e.getMessage(), 200);
        }
        task.setCallbackAttempts(attempt);
        task.setUpdateTime(LocalDateTime.now());
        if (error == null) {
            task.setCallbackStatus(AigcDetectionTask.CALLBACK_SENT);
            task.setCallbackError(null);
            taskMapper.updateById(task);
            log.info("AIGC callback sent, taskId={}, attempt={}", taskId, attempt);
            return;
        }
        task.setCallbackError(StringUtils.left(error, 500));
        boolean retry = attempt < props.getCallback().getMaxAttempts();
        task.setCallbackStatus(retry ? AigcDetectionTask.CALLBACK_PENDING : AigcDetectionTask.CALLBACK_FAILED);
        taskMapper.updateById(task);
        log.warn("AIGC callback failed, taskId={}, attempt={}, retry={}, error={}", taskId, attempt, retry, error);
        if (retry) {
            long delay = RETRY_DELAYS_SECONDS[Math.min(attempt - 1, RETRY_DELAYS_SECONDS.length - 1)];
            scheduler.schedule(() -> sendCallback(taskId), delay, TimeUnit.SECONDS);
        }
    }

    // ------------------------------------------------------------------ helpers

    private AigcDetectionService.Source source(String uid, Long apiKeyId, String channel, String taskId, Item item) {
        AigcApiKeyService.Principal key = apiKeyId == null ? null : apiKeyService.principalOf(apiKeyId);
        return AigcDetectionService.Source.builder()
                .uid(uid)
                .channel(channel)
                .apiKeyId(apiKeyId)
                .taskId(taskId)
                .url(item.url())
                .dataId(item.dataId())
                .fileName(item.fileName())
                .quotaOwner(key == null ? null : "api:" + key.keyId())
                .quotaLimit(key == null ? 0 : key.dailyQuota())
                .build();
    }

    private AigcDetectionTask owned(String uid, String taskId) {
        AigcDetectionTask task = taskMapper.selectOne(Wrappers.lambdaQuery(AigcDetectionTask.class)
                .eq(AigcDetectionTask::getTaskId, taskId));
        if (task == null || !StringUtils.equals(task.getUid(), uid)) {
            throw new IllegalArgumentException("任务不存在：" + taskId);
        }
        return task;
    }

    private List<AigcDetectionRecord> records(String taskId) {
        return recordMapper.selectList(Wrappers.lambdaQuery(AigcDetectionRecord.class)
                .eq(AigcDetectionRecord::getTaskId, taskId)
                .orderByAsc(AigcDetectionRecord::getId));
    }

    private JSONObject resultJson(AigcDetectionRecord r) {
        JSONObject o = new JSONObject()
                .fluentPut("recordId", r.getId())
                .fluentPut("dataId", r.getDataId())
                .fluentPut("url", r.getSourceUrl())
                .fluentPut("status", r.getStatus())
                .fluentPut("sha256", r.getSha256())
                .fluentPut("mediaType", r.getMediaType())
                .fluentPut("verdict", r.getVerdict())
                .fluentPut("verdictLabel", Aigc.label(Aigc.VERDICT_LABELS, r.getVerdict()))
                .fluentPut("confidence", r.getConfidence())
                .fluentPut("error", r.getError());
        if (StringUtils.isNotBlank(r.getVerdictDetail())) {
            JSONObject d = JSON.parseObject(r.getVerdictDetail());
            o.put("headline", d.getString("headline"));
            o.put("basis", d.getJSONArray("basis"));
        }
        return o;
    }

    private static JSONObject taskJson(AigcDetectionTask t) {
        return new JSONObject()
                .fluentPut("taskId", t.getTaskId())
                .fluentPut("status", t.getStatus())
                .fluentPut("total", t.getTotal())
                .fluentPut("finished", t.getFinished())
                .fluentPut("callbackStatus", t.getCallbackStatus())
                .fluentPut("callbackAttempts", t.getCallbackAttempts())
                .fluentPut("callbackError", t.getCallbackError())
                .fluentPut("createTime", t.getCreateTime() == null ? null : t.getCreateTime().toString());
    }

    private void checkCallbackUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("callbackUrl 不合法");
        }
        String scheme = StringUtils.lowerCase(uri.getScheme(), Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme) || StringUtils.isBlank(uri.getHost())) {
            throw new IllegalArgumentException("callbackUrl 只支持 http / https");
        }
        if (props.getCallback().isAllowPrivate()) {
            return;
        }
        try {
            for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                if (SsrfValidators.isRestrictedAddress(a)) {
                    throw new IllegalArgumentException("callbackUrl 不能指向内网地址");
                }
            }
        } catch (java.net.UnknownHostException e) {
            throw new IllegalArgumentException("callbackUrl 域名无法解析");
        }
    }

    static String sign(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

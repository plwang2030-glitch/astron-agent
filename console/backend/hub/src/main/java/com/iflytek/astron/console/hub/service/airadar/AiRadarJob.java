package com.iflytek.astron.console.hub.service.airadar;

import com.iflytek.astron.console.hub.entity.airadar.RadarSubscription;
import com.iflytek.astron.console.toolkit.util.RedisUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

/**
 * Radar schedule (Asia/Shanghai):
 * <ul>
 * <li>Every 2 hours 06:00–22:00: collect all built-in sources (custom feeds are collected with
 * their owner's briefing).</li>
 * <li>07:30 daily: each subscribed user's agent writes the day's briefing in the background.</li>
 * <li>20:00 Sunday: the weekly topic-library session.</li>
 * <li>03:40 daily: items past the retention period are deleted.</li>
 * </ul>
 * A Redis lock keeps several hub instances from running the same job. Override times with
 * {@code astron.airadar.job.*-cron}; {@code astron.airadar.job.enabled=false} turns them off.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "astron.airadar.job.enabled", havingValue = "true", matchIfMissing = true)
public class AiRadarJob {

    private final RadarCollector collector;
    private final RadarBriefingService briefings;
    private final RadarSubscriptionService subscriptions;
    private final RedisUtil redisUtil;

    @Scheduled(cron = "${astron.airadar.job.collect-cron:0 5 6-22/2 * * *}", zone = "Asia/Shanghai")
    public void collect() {
        locked("collect", 900, () -> collector.collect(null, null, null));
    }

    @Scheduled(cron = "${astron.airadar.job.daily-cron:0 30 7 * * *}", zone = "Asia/Shanghai")
    public void daily() {
        locked("daily", 600, () -> {
            for (RadarSubscription s : subscriptions.all()) {
                if (!Objects.equals(s.getDailyEnabled(), 0)) {
                    briefings.runScheduled(s.getUid(), Radar.DAILY);
                }
            }
        });
    }

    @Scheduled(cron = "${astron.airadar.job.weekly-cron:0 0 20 * * SUN}", zone = "Asia/Shanghai")
    public void weekly() {
        locked("weekly", 600, () -> {
            for (RadarSubscription s : subscriptions.all()) {
                if (!Objects.equals(s.getWeeklyEnabled(), 0)) {
                    briefings.runScheduled(s.getUid(), Radar.WEEKLY);
                }
            }
        });
    }

    @Scheduled(cron = "${astron.airadar.job.purge-cron:0 40 3 * * *}", zone = "Asia/Shanghai")
    public void purge() {
        locked("purge", 600, () -> log.info("AI radar purge done, deleted={}", collector.purge()));
    }

    private void locked(String name, long ttlSeconds, Runnable action) {
        String key = "ai-radar:job:" + name;
        String token = UUID.randomUUID().toString();
        if (!redisUtil.tryLock(key, ttlSeconds, token)) {
            log.debug("AI radar job skipped: running elsewhere, job={}", name);
            return;
        }
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("AI radar job failed, job={}, errorType={}, msg={}", name, e.getClass().getSimpleName(), e.getMessage());
        } finally {
            redisUtil.unlock(key, token);
        }
    }
}

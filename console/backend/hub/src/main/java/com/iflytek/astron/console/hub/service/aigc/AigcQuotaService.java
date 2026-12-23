package com.iflytek.astron.console.hub.service.aigc;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Daily check limits: free chat checks per user (个人入口限次数) and per API key quota. The same file
 * checked again by the same owner on the same day is not counted twice.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcQuotaService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Duration TTL = Duration.ofHours(26);

    private final RedissonClient redisson;
    private final AigcProperties props;

    public record Usage(int used, int limit) {
        public boolean unlimited() {
            return limit <= 0;
        }

        public int remaining() {
            return unlimited() ? -1 : Math.max(0, limit - used);
        }
    }

    public static class QuotaExceededException extends IllegalArgumentException {
        public QuotaExceededException(String message) {
            super(message);
        }
    }

    public int chatLimit(String uid) {
        return props.getUnlimitedUids().contains(uid) ? 0 : props.getFreeDailyQuota();
    }

    public Usage chatUsage(String uid) {
        return new Usage((int) counter("chat:" + uid).get(), chatLimit(uid));
    }

    public Usage apiUsage(long keyId, int dailyQuota) {
        return new Usage((int) counter("api:" + keyId).get(), dailyQuota);
    }

    /** Counts one check of {@code sha256} for the owner; throws when the day's limit is used up. */
    public void consume(String owner, int limit, String sha256) {
        if (limit <= 0) {
            return;
        }
        RBucket<String> seen = redisson.getBucket(key("seen:" + owner + ":" + sha256));
        if (seen.isExists()) {
            return;
        }
        RAtomicLong counter = counter(owner);
        long used = counter.incrementAndGet();
        counter.expire(TTL);
        if (used > limit) {
            counter.decrementAndGet();
            log.info("AIGC quota exceeded, owner={}, limit={}", owner, limit);
            throw new QuotaExceededException("今日免费检测次数已用完（每天 " + limit + " 次），请明天再试或联系管理员开通。");
        }
        seen.set("1", TTL);
    }

    private RAtomicLong counter(String owner) {
        return redisson.getAtomicLong(key("count:" + owner));
    }

    private static String key(String suffix) {
        return "aigc:quota:" + LocalDate.now(ZONE).format(DateTimeFormatter.BASIC_ISO_DATE) + ":" + suffix;
    }
}

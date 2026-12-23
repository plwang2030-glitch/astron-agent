package com.iflytek.astron.console.hub.service.airadar;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Settings of the AI information radar ({@code astron.airadar.*}): fetch limits, API identities and
 * the briefing run budget. Schedules are set with {@code astron.airadar.job.*-cron}.
 */
@Data
@Component
@ConfigurationProperties(prefix = "astron.airadar")
public class AiRadarProperties {

    /** SEC EDGAR requires a User-Agent naming the caller and a contact e-mail. */
    private String secUserAgent = "AstronAgent AI-Radar admin@example.com";
    private int fetchTimeoutSeconds = 20;
    private long maxPageBytes = 6L * 1024 * 1024;
    /** Newest items kept per source and collection. */
    private int maxItemsPerSource = 30;
    /** Items older than this are not stored (feeds often carry years of history). */
    private int maxItemAgeDays = 14;
    /** Stored items are deleted after this many days. */
    private int retentionDays = 60;
    /** Allow user-added feeds and {@code read} URLs on private addresses (local testing only). */
    private boolean allowPrivateUrls = false;
    /** Time budget of one scheduled briefing run. */
    private int briefingBudgetMinutes = 20;
    /** A collection younger than this is reused by the briefing run. */
    private int freshMinutes = 90;
}

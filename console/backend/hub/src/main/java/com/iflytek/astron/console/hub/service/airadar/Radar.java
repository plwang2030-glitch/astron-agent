package com.iflytek.astron.console.hub.service.airadar;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Vocabulary of the AI radar. Information is graded by exclusivity:
 * <ul>
 * <li>{@link #FIRST} 一手: only the user has it (own work, sales' customer quotes, peer groups,
 * vendors' architects, interviews). It lives in the notebook and is never fetched.</li>
 * <li>{@link #SECOND} 二手: raw material that must be processed to be understood: papers, official
 * releases, repositories and models, filings, tenders, job ads, reports.</li>
 * <li>{@link #THIRD} 三手: articles already written by media and newsletters. Leads and distribution,
 * never evidence.</li>
 * </ul>
 */
public final class Radar {

    private Radar() {}

    public static final String FIRST = "FIRST";
    public static final String SECOND = "SECOND";
    public static final String THIRD = "THIRD";

    // ---------------------------------------------------------------- categories
    public static final String PAPER = "PAPER";
    public static final String OPEN_SOURCE = "OPEN_SOURCE";
    public static final String OFFICIAL = "OFFICIAL";
    public static final String ENGINEERING = "ENGINEERING";
    public static final String NEWSLETTER = "NEWSLETTER";
    public static final String MEDIA = "MEDIA";
    public static final String ENTERPRISE = "ENTERPRISE";
    public static final String POLICY = "POLICY";
    public static final String CAPITAL = "CAPITAL";
    public static final String CUSTOM = "CUSTOM";

    // ---------------------------------------------------------------- source types
    public static final String RSS = "RSS";
    public static final String HTML_LINKS = "HTML_LINKS";
    public static final String HF_PAPERS = "HF_PAPERS";
    public static final String HF_MODELS = "HF_MODELS";
    public static final String HF_SPACES = "HF_SPACES";
    public static final String HF_ORG_MODELS = "HF_ORG_MODELS";
    public static final String GITHUB_TRENDING = "GITHUB_TRENDING";
    public static final String SEC_FTS = "SEC_FTS";
    public static final String CNINFO = "CNINFO";

    // ---------------------------------------------------------------- notebook
    public static final String NOTE_FIRST_HAND = "FIRST_HAND";
    public static final String NOTE_CLUE = "CLUE";
    public static final String NOTE_TOPIC = "TOPIC";
    public static final String OPEN = "OPEN";
    public static final String USED = "USED";
    public static final String DROPPED = "DROPPED";

    // ---------------------------------------------------------------- briefings
    public static final String DAILY = "DAILY";
    public static final String WEEKLY = "WEEKLY";
    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    public static final Map<String, String> TIER_LABELS = Map.of(
            FIRST, "一手",
            SECOND, "二手（原始材料）",
            THIRD, "三手（媒体报道，仅作线索）");

    public static final Map<String, String> CATEGORY_LABELS = new LinkedHashMap<>();

    static {
        CATEGORY_LABELS.put(PAPER, "论文");
        CATEGORY_LABELS.put(OPEN_SOURCE, "开源");
        CATEGORY_LABELS.put(OFFICIAL, "官方发布");
        CATEGORY_LABELS.put(ENGINEERING, "工程实践");
        CATEGORY_LABELS.put(NEWSLETTER, "Newsletter");
        CATEGORY_LABELS.put(MEDIA, "中文媒体");
        CATEGORY_LABELS.put(ENTERPRISE, "企业落地与财报");
        CATEGORY_LABELS.put(POLICY, "政策");
        CATEGORY_LABELS.put(CAPITAL, "资本");
        CATEGORY_LABELS.put(CUSTOM, "自定义订阅");
    }

    public static final Map<String, String> FIRST_HAND_SOURCES = new LinkedHashMap<>();

    static {
        FIRST_HAND_SOURCES.put("WORK", "工作现场（立项评审、复盘、预算审批、周会）");
        FIRST_HAND_SOURCES.put("SALES", "销售 / 售前的客户原话");
        FIRST_HAND_SOURCES.put("PEER", "同行群（AI 负责人、CIO、厂商技术群）");
        FIRST_HAND_SOURCES.put("VENDOR", "云厂商 / 大模型厂商解决方案架构师");
        FIRST_HAND_SOURCES.put("HIRING", "招聘面试与猎头沟通");
        FIRST_HAND_SOURCES.put("OTHER", "其他");
    }

    public static String label(Map<String, String> labels, String key) {
        return key == null ? "" : labels.getOrDefault(key, key);
    }
}

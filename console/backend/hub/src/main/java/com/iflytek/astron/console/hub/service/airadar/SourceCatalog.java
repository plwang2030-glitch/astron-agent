package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSONObject;

import java.util.List;
import java.util.Optional;

/**
 * Built-in sources, chosen for authority rather than volume. Official REST APIs are used where they
 * exist (Hugging Face, SEC EDGAR, 巨潮资讯), RSS / Atom where the publisher offers it, and a link list
 * of the publisher's own news page otherwise. Sources without any machine-readable access (tenders,
 * policy sites, job boards, funding databases, WeChat-only media) are covered by the agents through
 * web search instead.
 */
public final class SourceCatalog {

    private SourceCatalog() {}

    /**
     * @param param type-specific: RSS / HTML_LINKS link regex, search keywords, ...
     * @param prefix HTML_LINKS: base URL prepended to relative links
     */
    public record Source(String id, String name, String tier, String category, String type, String url, String lang,
            String param, String prefix, String note) {

        public JSONObject toJson() {
            return new JSONObject()
                    .fluentPut("id", id)
                    .fluentPut("name", name)
                    .fluentPut("tier", tier)
                    .fluentPut("tierLabel", Radar.label(Radar.TIER_LABELS, tier))
                    .fluentPut("category", category)
                    .fluentPut("categoryLabel", Radar.label(Radar.CATEGORY_LABELS, category))
                    .fluentPut("type", type)
                    .fluentPut("url", url)
                    .fluentPut("lang", lang)
                    .fluentPut("note", note);
        }
    }

    private static Source rss(String id, String name, String tier, String category, String url, String lang, String note) {
        return new Source(id, name, tier, category, Radar.RSS, url, lang, null, null, note);
    }

    private static Source links(String id, String name, String tier, String category, String url, String pattern,
            String prefix, String lang, String note) {
        return new Source(id, name, tier, category, Radar.HTML_LINKS, url, lang, pattern, prefix, note);
    }

    public static final List<Source> BUILT_IN = List.of(
            // 技术前沿：论文
            new Source("hf_papers", "Hugging Face Daily Papers", Radar.SECOND, Radar.PAPER, Radar.HF_PAPERS,
                    "https://huggingface.co/api/daily_papers", "en", null, null, "社区每日论文热榜，按点赞排序"),
            // 技术前沿：开源
            new Source("github_trending", "GitHub Trending（今日）", Radar.SECOND, Radar.OPEN_SOURCE, Radar.GITHUB_TRENDING,
                    "https://github.com/trending?since=daily", "en", null, null, "当日新增 star 最多的仓库"),
            new Source("hf_models", "Hugging Face 热门模型", Radar.SECOND, Radar.OPEN_SOURCE, Radar.HF_MODELS,
                    "https://huggingface.co/api/models?sort=trendingScore&limit=30", "en", null, null, "按 trendingScore"),
            new Source("hf_spaces", "Hugging Face 热门 Spaces", Radar.SECOND, Radar.OPEN_SOURCE, Radar.HF_SPACES,
                    "https://huggingface.co/api/spaces?sort=trendingScore&limit=20", "en", null, null, "热门应用演示"),
            // 官方博客
            rss("openai", "OpenAI News", Radar.SECOND, Radar.OFFICIAL, "https://openai.com/news/rss.xml", "en", null),
            links("anthropic", "Anthropic News", Radar.SECOND, Radar.OFFICIAL, "https://www.anthropic.com/news",
                    // Articles have hyphenated slugs; single words are category pages.
                    "href=\"(/news/[a-z0-9]+(?:-[a-z0-9]+)+)\"", "https://www.anthropic.com", "en", "官网新闻页（无 RSS）"),
            rss("deepmind", "Google DeepMind Blog", Radar.SECOND, Radar.OFFICIAL, "https://deepmind.google/blog/rss.xml", "en", null),
            rss("google_ai", "Google AI Blog", Radar.SECOND, Radar.OFFICIAL, "https://blog.google/technology/ai/rss/", "en", null),
            links("deepseek", "DeepSeek 新闻", Radar.SECOND, Radar.OFFICIAL, "https://api-docs.deepseek.com/zh-cn/news/news250120",
                    "href=\"(/zh-cn/news/news[0-9]{4,6}/?)\"", "https://api-docs.deepseek.com", "zh", "API 文档站的发布记录"),
            // 国产与海外大厂的开源权重发布（官方 Hugging Face 组织账号，按创建时间）
            new Source("hf_labs_cn", "国产大模型开源发布（HF 官方账号）", Radar.SECOND, Radar.OFFICIAL, Radar.HF_ORG_MODELS,
                    "https://huggingface.co/api/models", "en",
                    "Qwen,deepseek-ai,moonshotai,zai-org,MiniMaxAI,tencent,baidu,ByteDance-Seed,stepfun-ai,XiaomiMiMo,internlm",
                    null, "通义、DeepSeek、月之暗面、智谱、MiniMax、腾讯、百度、字节 Seed、阶跃、小米、书生"),
            new Source("hf_labs_global", "海外大厂开源发布（HF 官方账号）", Radar.SECOND, Radar.OFFICIAL, Radar.HF_ORG_MODELS,
                    "https://huggingface.co/api/models", "en",
                    "meta-llama,google,mistralai,nvidia,microsoft,openai,allenai,apple", null,
                    "Meta、Google、Mistral、NVIDIA、Microsoft、OpenAI、Ai2、Apple"),
            links("kimi", "月之暗面 Kimi Blog", Radar.SECOND, Radar.OFFICIAL, "https://www.kimi.com/blog/",
                    "href=\"(/(?:en/)?blog/[a-z0-9][a-z0-9-]{2,})\"", "https://www.kimi.com", "en", "官网博客页（无 RSS）"),
            // 工程实践
            rss("simonw", "Simon Willison's Weblog", Radar.THIRD, Radar.ENGINEERING, "https://simonwillison.net/atom/everything/",
                    "en", "Agent / LLM 工程实践必读"),
            rss("latent_space", "Latent Space", Radar.THIRD, Radar.ENGINEERING, "https://www.latent.space/feed", "en",
                    "AI 工程师播客与长文"),
            // Newsletter
            rss("import_ai", "Import AI（Jack Clark）", Radar.THIRD, Radar.NEWSLETTER, "https://importai.substack.com/feed", "en", null),
            rss("tldr_ai", "TLDR AI", Radar.THIRD, Radar.NEWSLETTER, "https://tldr.tech/api/rss/ai", "en", null),
            links("the_batch", "The Batch（吴恩达）", Radar.THIRD, Radar.NEWSLETTER, "https://www.deeplearning.ai/the-batch/",
                    "href=\"(/the-batch/issue-[0-9]+/?)\"", "https://www.deeplearning.ai", "en", "官网期刊页（无 RSS）"),
            // 中文垂类媒体
            rss("qbitai", "量子位", Radar.THIRD, Radar.MEDIA, "https://www.qbitai.com/feed", "zh", null),
            rss("infoq_cn", "InfoQ 中文", Radar.THIRD, Radar.MEDIA, "https://www.infoq.cn/feed", "zh", null),
            // 企业落地：上市公司披露
            new Source("sec_ai", "SEC EDGAR 披露（提及 AI）", Radar.SECOND, Radar.ENTERPRISE, Radar.SEC_FTS,
                    "https://efts.sec.gov/LATEST/search-index", "en",
                    "\"generative AI\" \"AI agents\" \"agentic AI\"", null, "美股 8-K / 10-Q / 10-K 全文检索"),
            new Source("cninfo_ai", "巨潮资讯公告（大模型 / 智能体 / 算力）", Radar.SECOND, Radar.ENTERPRISE, Radar.CNINFO,
                    "http://www.cninfo.com.cn/new/fulltextSearch/full", "zh", "大模型,智能体,AI 智能体,算力", null,
                    "A 股上市公司公告标题检索"));

    /** Covered by web search in the skills: no API or feed is available. */
    public static final List<JSONObject> WEB_SEARCH_ONLY = List.of(
            hint("机器之心 / 新智元 / 36氪", Radar.MEDIA, "无公开 RSS，用 web_search 按站点或标题搜索"),
            hint("中国政府采购网 / 企查查招投标", Radar.ENTERPRISE, "检索有频率限制，用 web_search：site:ccgp.gov.cn 大模型 中标"),
            hint("Boss 直聘 / 猎聘 招聘 JD", Radar.ENTERPRISE, "平台禁止抓取，用 web_search 搜岗位名称和公司"),
            hint("阿里云 / 华为云 / 火山引擎 客户案例", Radar.ENTERPRISE, "用 web_search：site:aliyun.com 客户案例 大模型"),
            hint("麦肯锡 / Gartner / IDC / BCG / 埃森哲 报告", Radar.ENTERPRISE, "用 web_search 找结论页和数据图"),
            hint("工信部 / 网信办 / 各省经信局 / 中国信通院", Radar.POLICY, "用 web_search：site:miit.gov.cn 人工智能"),
            hint("IT桔子 / 烯牛数据 融资", Radar.CAPITAL, "数据需付费账号，用 web_search 查融资新闻后溯源到公司公告"),
            hint("Stanford HAI AI Index", Radar.CAPITAL, "年度报告，可直接引用数据"),
            hint("alphaXiv 热榜", Radar.PAPER, "无公开 API，与 HF Daily Papers 互为补充"));

    private static JSONObject hint(String name, String category, String how) {
        return new JSONObject().fluentPut("name", name)
                .fluentPut("category", category)
                .fluentPut("categoryLabel", Radar.label(Radar.CATEGORY_LABELS, category))
                .fluentPut("how", how);
    }

    public static Optional<Source> find(String id) {
        return BUILT_IN.stream().filter(s -> s.id().equals(id)).findFirst();
    }
}

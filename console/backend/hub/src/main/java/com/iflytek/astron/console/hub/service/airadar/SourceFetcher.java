package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads one source into normalised items. Each source type uses the publisher's own access path:
 * the Hugging Face Hub REST API, SEC EDGAR full-text search, the 巨潮资讯 disclosure search, RSS /
 * Atom, or the publisher's news page. Parsing is defensive: a changed page yields fewer items, not
 * an exception for the whole collection.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SourceFetcher {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** Article pages fetched per link-list source and run, to read their titles and dates. */
    private static final int MAX_LINK_PAGES = 8;

    private final RadarHttp http;
    private final AiRadarProperties props;

    /** A normalised entry before it is stored. */
    public record Fetched(String title, String url, String summary, String author, LocalDateTime publishedAt,
            JSONObject metrics) {}

    /**
     * @param known URLs already stored; link-list sources skip reading those pages again
     */
    public List<Fetched> fetch(SourceCatalog.Source s, Predicate<String> known) {
        return switch (s.type()) {
            case Radar.RSS -> rss(s, false);
            case Radar.HTML_LINKS -> links(s, known);
            case Radar.HF_PAPERS -> hfPapers(s);
            case Radar.HF_MODELS -> hfRepos(s, "https://huggingface.co/");
            case Radar.HF_SPACES -> hfRepos(s, "https://huggingface.co/spaces/");
            case Radar.HF_ORG_MODELS -> hfOrgModels(s);
            case Radar.GITHUB_TRENDING -> githubTrending(s);
            case Radar.SEC_FTS -> secSearch(s.param(), 3, 20);
            case Radar.CNINFO -> cninfo(List.of(s.param().split(",")), 3, 30);
            default -> throw new IllegalArgumentException("未知信源类型：" + s.type());
        };
    }

    /** User-added feeds: same parser, the URL is checked as user input. */
    public List<Fetched> customFeed(SourceCatalog.Source s) {
        return rss(s, true);
    }

    // ------------------------------------------------------------------ RSS / Atom

    private List<Fetched> rss(SourceCatalog.Source s, boolean userSupplied) {
        org.w3c.dom.Document doc = null;
        Exception last = null;
        // Feeds occasionally come back truncated or compressed; one retry costs little.
        for (int attempt = 0; attempt < 2 && doc == null; attempt++) {
            RadarHttp.Page page = http.get(s.url(),
                    Map.of("Accept", "application/rss+xml, application/atom+xml, application/xml;q=0.9, */*;q=0.5"),
                    userSupplied);
            try {
                doc = secureBuilder().parse(new ByteArrayInputStream(page.body()));
            } catch (Exception e) {
                last = e;
                log.info("AI radar feed parse failed, source={}, attempt={}, bytes={}, errorType={}", s.id(), attempt + 1,
                        page.body().length, e.getClass().getSimpleName());
            }
        }
        if (doc == null) {
            throw new RadarHttp.FetchException("不是有效的 RSS / Atom：" + last.getClass().getSimpleName());
        }
        List<Fetched> out = new ArrayList<>();
        NodeList items = doc.getElementsByTagNameNS("*", "item");
        boolean atom = items.getLength() == 0;
        if (atom) {
            items = doc.getElementsByTagNameNS("*", "entry");
        }
        for (int i = 0; i < items.getLength() && out.size() < props.getMaxItemsPerSource(); i++) {
            Element e = (Element) items.item(i);
            String title = clean(text(e, "title"));
            String link = atom ? atomLink(e) : text(e, "link");
            if (StringUtils.isBlank(link)) {
                link = text(e, "guid");
            }
            if (StringUtils.isBlank(title) || StringUtils.isBlank(link) || !link.startsWith("http")) {
                continue;
            }
            String body = firstNonBlank(text(e, "description"), text(e, "summary"), text(e, "encoded"), text(e, "content"));
            String author = firstNonBlank(text(e, "creator"), text(e, "author") == null ? null : clean(text(e, "author")));
            LocalDateTime when = parseDate(firstNonBlank(text(e, "pubDate"), text(e, "published"), text(e, "updated"),
                    text(e, "date")));
            out.add(new Fetched(title, link.trim(), excerpt(body, 600), StringUtils.left(author, 255), when, null));
        }
        return out;
    }

    private static DocumentBuilder secureBuilder() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return f.newDocumentBuilder();
    }

    private static String text(Element parent, String localName) {
        NodeList list = parent.getElementsByTagNameNS("*", localName);
        for (int i = 0; i < list.getLength(); i++) {
            Node n = list.item(i);
            // Only direct children: nested <source><title> etc. must not win.
            if (n.getParentNode() == parent) {
                String t = n.getTextContent();
                if (StringUtils.isNotBlank(t)) {
                    return t.trim();
                }
            }
        }
        return null;
    }

    private static String atomLink(Element entry) {
        NodeList links = entry.getElementsByTagNameNS("*", "link");
        String first = null;
        for (int i = 0; i < links.getLength(); i++) {
            Element l = (Element) links.item(i);
            if (l.getParentNode() != entry) {
                continue;
            }
            String href = l.getAttribute("href");
            String rel = l.getAttribute("rel");
            if (StringUtils.isBlank(rel) || "alternate".equals(rel)) {
                return href;
            }
            if (first == null) {
                first = href;
            }
        }
        return first;
    }

    // ------------------------------------------------------------------ publisher news pages

    private List<Fetched> links(SourceCatalog.Source s, Predicate<String> known) {
        String html = http.get(s.url(), null, false).text();
        Matcher m = Pattern.compile(s.param()).matcher(html);
        Set<String> urls = new LinkedHashSet<>();
        while (m.find() && urls.size() < props.getMaxItemsPerSource()) {
            String path = m.group(1);
            String url = path.startsWith("http") ? path : s.prefix() + path;
            url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            if (!url.equals(StringUtils.removeEnd(s.url(), "/"))) {
                urls.add(url);
            }
        }
        List<Fetched> out = new ArrayList<>();
        int read = 0;
        for (String url : urls) {
            if (known.test(url) || read >= MAX_LINK_PAGES) {
                // Stored before, or over the page budget: the collector keeps the stored copy.
                if (!known.test(url)) {
                    out.add(new Fetched(slugTitle(url), url, null, null, urlDate(url), null));
                }
                continue;
            }
            read++;
            try {
                Document d = Jsoup.parse(http.get(url, null, false).text(), url);
                String title = firstNonBlank(d.select("meta[property=og:title]").attr("content"), d.title(), slugTitle(url));
                String desc = firstNonBlank(d.select("meta[property=og:description]").attr("content"),
                        d.select("meta[name=description]").attr("content"));
                LocalDateTime when = parseDate(firstNonBlank(d.select("meta[property=article:published_time]").attr("content"),
                        d.select("time[datetime]").attr("datetime"), jsonLdDate(d)));
                if (when == null) {
                    when = urlDate(url);
                }
                out.add(new Fetched(StringUtils.left(clean(title), 500), url, excerpt(desc, 600), null, when, null));
            } catch (RuntimeException e) {
                log.info("AI radar page skipped, source={}, url={}, msg={}", s.id(), url, e.getMessage());
                out.add(new Fetched(slugTitle(url), url, null, null, urlDate(url), null));
            }
        }
        return out;
    }

    private static String jsonLdDate(Document d) {
        Matcher m = Pattern.compile("\"datePublished\"\\s*:\\s*\"([^\"]+)\"").matcher(d.select("script[type=application/ld+json]").html());
        return m.find() ? m.group(1) : null;
    }

    private static final Pattern URL_YMD = Pattern.compile("/(20\\d{2})[/-](\\d{1,2})[/-](\\d{1,2})(?:/|$)");
    private static final Pattern URL_NEWS_YYMMDD = Pattern.compile("news(\\d{2})(\\d{2})(\\d{2})(?:/|$)");

    /** Dates written into the URL: /2026/12/09/ or DeepSeek's news261113 (yyMMdd). */
    static LocalDateTime urlDate(String url) {
        try {
            Matcher m = URL_YMD.matcher(url);
            if (m.find()) {
                return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)))
                        .atStartOfDay();
            }
            m = URL_NEWS_YYMMDD.matcher(url);
            if (m.find()) {
                return LocalDate.of(2000 + Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)))
                        .atStartOfDay();
            }
        } catch (RuntimeException ignored) {
            // not a date
        }
        return null;
    }

    private static String slugTitle(String url) {
        String slug = StringUtils.substringAfterLast(StringUtils.removeEnd(url, "/"), "/");
        return StringUtils.capitalize(slug.replace('-', ' '));
    }

    // ------------------------------------------------------------------ Hugging Face Hub API

    private List<Fetched> hfPapers(SourceCatalog.Source s) {
        JSONArray arr = JSON.parseArray(http.get(s.url() + "?limit=50", Map.of("Accept", "application/json"), false).text());
        List<Fetched> out = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            JSONObject p = o.getJSONObject("paper");
            if (p == null) {
                continue;
            }
            JSONObject metrics = new JSONObject().fluentPut("upvotes", p.getInteger("upvotes"))
                    .fluentPut("comments", o.getInteger("numComments"))
                    .fluentPut("keywords", p.getJSONArray("ai_keywords"));
            String org = p.getJSONObject("organization") == null ? null : p.getJSONObject("organization").getString("fullname");
            JSONArray authors = p.getJSONArray("authors");
            String author = org;
            if (author == null && authors != null && !authors.isEmpty()) {
                author = authors.getJSONObject(0).getString("name") + (authors.size() > 1 ? " 等" : "");
            }
            out.add(new Fetched(clean(p.getString("title")), "https://huggingface.co/papers/" + p.getString("id"),
                    excerpt(firstNonBlank(p.getString("ai_summary"), p.getString("summary")), 600),
                    StringUtils.left(author, 255), parseDate(firstNonBlank(p.getString("submittedOnDailyAt"),
                            o.getString("publishedAt"))),
                    metrics));
        }
        out.sort((a, b) -> Integer.compare(b.metrics().getIntValue("upvotes"), a.metrics().getIntValue("upvotes")));
        return out.subList(0, Math.min(out.size(), props.getMaxItemsPerSource()));
    }

    private List<Fetched> hfRepos(SourceCatalog.Source s, String base) {
        JSONArray arr = JSON.parseArray(http.get(s.url(), Map.of("Accept", "application/json"), false).text());
        List<Fetched> out = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String id = o.getString("id");
            JSONObject metrics = new JSONObject().fluentPut("likes", o.getInteger("likes"))
                    .fluentPut("trendingScore", o.getInteger("trendingScore"))
                    .fluentPut("downloads", o.getInteger("downloads"))
                    .fluentPut("created", StringUtils.left(o.getString("createdAt"), 10));
            String kind = firstNonBlank(o.getString("pipeline_tag"), o.getString("sdk"), "");
            // A trending list is dated by the day it trends; the creation date goes into metrics.
            out.add(new Fetched(id, base + id, StringUtils.isBlank(kind) ? null : kind, StringUtils.substringBefore(id, "/"),
                    LocalDate.now(ZONE).atStartOfDay(), metrics));
        }
        return out;
    }

    /** Newest models of each organisation, dated by creation: a new entry is a new release. */
    private List<Fetched> hfOrgModels(SourceCatalog.Source s) {
        List<Fetched> out = new ArrayList<>();
        int failures = 0;
        for (String author : s.param().split(",")) {
            String a = author.trim();
            try {
                JSONArray arr = JSON.parseArray(http.get(s.url() + "?author=" + enc(a) + "&sort=createdAt&direction=-1&limit=5",
                        Map.of("Accept", "application/json"), false).text());
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    JSONObject metrics = new JSONObject().fluentPut("likes", o.getInteger("likes"))
                            .fluentPut("downloads", o.getInteger("downloads"))
                            .fluentPut("org", a);
                    out.add(new Fetched(o.getString("id"), "https://huggingface.co/" + o.getString("id"),
                            firstNonBlank(o.getString("pipeline_tag"), o.getString("library_name")), a,
                            parseDate(o.getString("createdAt")), metrics));
                }
            } catch (RuntimeException e) {
                failures++;
                log.info("AI radar HF org skipped, org={}, msg={}", a, e.getMessage());
            }
        }
        if (out.isEmpty() && failures > 0) {
            throw new RadarHttp.FetchException("Hugging Face 组织列表全部失败");
        }
        out.sort((x, y) -> y.publishedAt() == null || x.publishedAt() == null ? 0 : y.publishedAt().compareTo(x.publishedAt()));
        return out;
    }

    // ------------------------------------------------------------------ GitHub Trending (no API)

    private static final Pattern GH_REPO = Pattern.compile("<h2[^>]*>\\s*<a[^>]*href=\"/([^\"/]+/[^\"/]+)\"");
    private static final Pattern GH_DESC = Pattern.compile("<p class=\"col-9[^\"]*\">\\s*(.*?)\\s*</p>", Pattern.DOTALL);
    private static final Pattern GH_TODAY = Pattern.compile("([\\d,]+)\\s+stars? today");
    private static final Pattern GH_TOTAL = Pattern.compile("href=\"/[^\"]+/stargazers\"[^>]*>.*?</svg>\\s*([\\d,]+)", Pattern.DOTALL);
    private static final Pattern GH_LANG = Pattern.compile("itemprop=\"programmingLanguage\">([^<]+)<");

    private List<Fetched> githubTrending(SourceCatalog.Source s) {
        String html = http.get(s.url(), null, false).text();
        String[] rows = html.split("<article class=\"Box-row\">");
        List<Fetched> out = new ArrayList<>();
        LocalDateTime today = LocalDate.now(ZONE).atStartOfDay();
        for (int i = 1; i < rows.length; i++) {
            String r = rows[i];
            Matcher repo = GH_REPO.matcher(r);
            if (!repo.find()) {
                continue;
            }
            JSONObject metrics = new JSONObject()
                    .fluentPut("starsToday", number(GH_TODAY, r))
                    .fluentPut("stars", number(GH_TOTAL, r))
                    .fluentPut("language", group(GH_LANG, r));
            String desc = group(GH_DESC, r);
            out.add(new Fetched(repo.group(1), "https://github.com/" + repo.group(1),
                    desc == null ? null : excerpt(Jsoup.parse(desc).text(), 400), StringUtils.substringBefore(repo.group(1), "/"),
                    today, metrics));
        }
        if (out.isEmpty()) {
            throw new RadarHttp.FetchException("页面结构已变化，未解析到仓库");
        }
        return out;
    }

    private static Integer number(Pattern p, String s) {
        String g = group(p, s);
        return g == null ? null : Integer.valueOf(g.replace(",", ""));
    }

    private static String group(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1).trim() : null;
    }

    // ------------------------------------------------------------------ SEC EDGAR full-text search

    /**
     * Filings mentioning the phrases (each quoted phrase searched separately), newest first, one item
     * per filing.
     *
     * @param phrases space separated, each in double quotes, e.g. {@code "generative AI" "AI agents"}
     */
    public List<Fetched> secSearch(String phrases, int days, int limit) {
        Map<String, Fetched> byFiling = new LinkedHashMap<>();
        Matcher q = Pattern.compile("\"([^\"]+)\"").matcher(phrases);
        List<String> list = new ArrayList<>();
        while (q.find()) {
            list.add(q.group(1));
        }
        if (list.isEmpty()) {
            list.add(phrases.trim());
        }
        LocalDate end = LocalDate.now(ZONE);
        LocalDate start = end.minusDays(Math.max(1, days));
        for (String phrase : list) {
            String url = "https://efts.sec.gov/LATEST/search-index?q=" + enc("\"" + phrase + "\"") + "&forms=8-K,10-Q,10-K,20-F,6-K"
                    + "&dateRange=custom&startdt=" + start + "&enddt=" + end;
            JSONObject res = JSON.parseObject(http.get(url, Map.of("User-Agent", props.getSecUserAgent(),
                    "Accept", "application/json"), false).text());
            JSONArray hits = res.getJSONObject("hits") == null ? new JSONArray() : res.getJSONObject("hits").getJSONArray("hits");
            for (int i = 0; hits != null && i < hits.size(); i++) {
                JSONObject h = hits.getJSONObject(i);
                JSONObject src = h.getJSONObject("_source");
                String adsh = src.getString("adsh");
                if (adsh == null || byFiling.containsKey(adsh)) {
                    continue;
                }
                String cik = src.getJSONArray("ciks").getString(0).replaceFirst("^0+", "");
                String file = StringUtils.substringAfter(h.getString("_id"), ":");
                String company = src.getJSONArray("display_names") == null ? cik : src.getJSONArray("display_names").getString(0);
                String form = src.getString("form");
                JSONObject metrics = new JSONObject().fluentPut("form", form)
                        .fluentPut("matched", phrase)
                        .fluentPut("items", src.getJSONArray("items"))
                        .fluentPut("fileType", src.getString("file_type"));
                byFiling.put(adsh, new Fetched(StringUtils.left(company + " " + form + "（" + src.getString("file_date") + "）", 500),
                        "https://www.sec.gov/Archives/edgar/data/" + cik + "/" + adsh.replace("-", "") + "/" + file,
                        "全文提及「" + phrase + "」；文件 " + StringUtils.defaultString(src.getString("file_description"), file)
                                + (src.getJSONArray("items") == null || src.getJSONArray("items").isEmpty() ? ""
                                        : "；8-K 事项 " + src.getJSONArray("items")),
                        StringUtils.left(company, 255), parseDate(src.getString("file_date")), metrics));
            }
        }
        return byFiling.values().stream().limit(limit).toList();
    }

    // ------------------------------------------------------------------ 巨潮资讯 announcements

    /** A-share announcements whose title contains one of the keywords. */
    public List<Fetched> cninfo(List<String> keywords, int days, int limit) {
        Map<String, Fetched> byId = new LinkedHashMap<>();
        LocalDate end = LocalDate.now(ZONE);
        LocalDate start = end.minusDays(Math.max(1, days));
        for (String raw : keywords) {
            String kw = raw.trim();
            if (kw.isEmpty()) {
                continue;
            }
            String url = "http://www.cninfo.com.cn/new/fulltextSearch/full?searchkey=" + enc(kw) + "&sdate=" + start
                    + "&edate=" + end + "&isfulltext=false&sortName=pubdate&sortType=desc&pageNum=1&pageSize=30";
            JSONObject res = JSON.parseObject(http.postForm(url, Map.of("Accept", "application/json")).text());
            JSONArray arr = res.getJSONArray("announcements");
            for (int i = 0; arr != null && i < arr.size(); i++) {
                JSONObject a = arr.getJSONObject(i);
                String title = Jsoup.parse(StringUtils.defaultString(a.getString("announcementTitle"))).text();
                // The site tokenises the keyword; keep only titles that contain it as written.
                if (!title.replace(" ", "").contains(kw.replace(" ", "")) || byId.containsKey(a.getString("announcementId"))) {
                    continue;
                }
                Long ts = a.getLong("announcementTime");
                LocalDateTime when = ts == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZONE);
                byId.put(a.getString("announcementId"), new Fetched(StringUtils.left(title, 500),
                        "http://static.cninfo.com.cn/" + a.getString("adjunctUrl"),
                        "关键词「" + kw + "」；" + a.getString("secName") + "（" + a.getString("secCode") + "）公告",
                        a.getString("secName"), when, new JSONObject().fluentPut("secCode", a.getString("secCode"))
                                .fluentPut("matched", kw)));
            }
        }
        return byId.values().stream().limit(limit).toList();
    }

    // ------------------------------------------------------------------ helpers

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.RFC_1123_DATE_TIME,
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss zzz", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm Z", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", Locale.ENGLISH));

    static LocalDateTime parseDate(String s) {
        if (StringUtils.isBlank(s)) {
            return null;
        }
        String v = s.trim();
        try {
            return OffsetDateTime.parse(v).atZoneSameInstant(ZONE).toLocalDateTime();
        } catch (Exception ignored) {
            // next format
        }
        try {
            return Instant.parse(v).atZone(ZONE).toLocalDateTime();
        } catch (Exception ignored) {
            // next format
        }
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return ZonedDateTime.parse(v, f).withZoneSameInstant(ZONE).toLocalDateTime();
            } catch (Exception ignored) {
                // next format
            }
        }
        try {
            return LocalDateTime.parse(v.replace(' ', 'T'));
        } catch (Exception ignored) {
            // next format
        }
        try {
            return LocalDate.parse(v.substring(0, Math.min(10, v.length()))).atStartOfDay();
        } catch (Exception ignored) {
            return null;
        }
    }

    static String excerpt(String htmlOrText, int max) {
        if (StringUtils.isBlank(htmlOrText)) {
            return null;
        }
        String t = Jsoup.parse(htmlOrText).text();
        return StringUtils.abbreviate(StringUtils.normalizeSpace(t), max);
    }

    private static String clean(String s) {
        return s == null ? null : StringUtils.normalizeSpace(Jsoup.parse(s).text());
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (StringUtils.isNotBlank(v)) {
                return v;
            }
        }
        return null;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}

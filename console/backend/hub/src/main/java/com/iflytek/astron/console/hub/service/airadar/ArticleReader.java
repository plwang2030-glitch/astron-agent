package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSONObject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * Reads the original behind an item (二手信息加工): the main text of an article page, or the text of a
 * PDF such as an announcement, an earnings release or a paper. Output is truncated so it fits a
 * tool result.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleReader {

    private static final int DEFAULT_CHARS = 8_000;
    private static final int MAX_CHARS = 20_000;
    private static final int MAX_PDF_PAGES = 30;

    private final RadarHttp http;

    /**
     * @param find when set, returns the passages containing this phrase instead of the beginning. A
     *        10-Q runs past a million characters, so the head of it is only the cover page.
     */
    public JSONObject read(String url, Integer maxChars, String find, boolean userSupplied) {
        int limit = Math.max(1000, Math.min(maxChars == null ? DEFAULT_CHARS : maxChars, MAX_CHARS));
        RadarHttp.Page page = http.get(url, null, userSupplied);
        JSONObject out = new JSONObject().fluentPut("url", page.url());
        if (page.isPdf()) {
            try (PDDocument doc = Loader.loadPDF(page.body())) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(1);
                stripper.setEndPage(Math.min(doc.getNumberOfPages(), MAX_PDF_PAGES));
                String text = StringUtils.normalizeSpace(stripper.getText(doc));
                return out.fluentPut("type", "pdf")
                        .fluentPut("pages", doc.getNumberOfPages())
                        .fluentPut("pagesRead", Math.min(doc.getNumberOfPages(), MAX_PDF_PAGES))
                        .fluentPut("chars", text.length())
                        .fluentPut("text", select(text, find, limit, out));
            } catch (IOException e) {
                throw new RadarHttp.FetchException("PDF 无法解析：" + e.getMessage());
            }
        }
        Document d = Jsoup.parse(page.text(), page.url());
        d.select("script, style, noscript, nav, footer, header, aside, form, iframe, svg").remove();
        Element main = first(d, "article", "main", "[role=main]", ".post-content", ".article-content", ".entry-content");
        String text = StringUtils.normalizeSpace((main == null ? d.body() : main).text());
        String title = StringUtils.defaultIfBlank(d.select("meta[property=og:title]").attr("content"), d.title());
        String published = StringUtils.defaultIfBlank(d.select("meta[property=article:published_time]").attr("content"),
                d.select("time[datetime]").attr("datetime"));
        return out.fluentPut("type", "html")
                .fluentPut("title", title)
                .fluentPut("published", StringUtils.trimToNull(published))
                .fluentPut("chars", text.length())
                .fluentPut("text", select(text, find, limit, out));
    }

    /** Passages around every occurrence of {@code find}, or the beginning when it is not given. */
    private static String select(String text, String find, int limit, JSONObject out) {
        if (StringUtils.isBlank(find)) {
            if (text.length() > limit) {
                out.put("hint", "只返回了开头部分。要定位具体内容，用 find 传关键词（如 Data Center、营业收入、风险提示）。");
            }
            return cut(text, limit);
        }
        String needle = find.trim();
        int window = Math.max(600, Math.min(limit / 3, 4000));
        StringBuilder sb = new StringBuilder();
        int hits = 0;
        int lastEnd = -1;
        int at = StringUtils.indexOfIgnoreCase(text, needle);
        while (at >= 0 && sb.length() < limit) {
            int from = Math.max(0, at - window / 3);
            int to = Math.min(text.length(), at + needle.length() + window);
            if (from <= lastEnd) {
                // Overlaps the previous passage: extend it instead of repeating text.
                sb.append(text, Math.max(lastEnd, from), to);
            } else {
                sb.append(hits == 0 ? "" : "\n\n[…]\n\n").append(text, from, to);
            }
            lastEnd = to;
            hits++;
            at = StringUtils.indexOfIgnoreCase(text, needle, to);
        }
        out.put("find", needle);
        out.put("matches", hits);
        if (hits == 0) {
            out.put("hint", "全文没有这个关键词，返回的是开头部分。换一个说法再试（英文文件用英文关键词）。");
            return cut(text, limit);
        }
        return cut(sb.toString(), limit);
    }

    private static Element first(Document d, String... selectors) {
        Element best = null;
        for (String s : selectors) {
            for (Element e : d.select(s)) {
                if (best == null || e.text().length() > best.text().length()) {
                    best = e;
                }
            }
            if (best != null && best.text().length() > 400) {
                return best;
            }
        }
        return best;
    }

    private static String cut(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) + "…（已截断，共 " + text.length() + " 字）" : text;
    }
}

package com.iflytek.astron.console.hub.service.airadar;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Company disclosures as second-hand material: SEC EDGAR (official submissions API and full-text
 * search) for US-listed AI companies and 巨潮资讯 for A-share announcements. Earnings call transcripts
 * are not published by any free official API; the skills find them through web search and the
 * company's investor-relations page.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FilingService {

    private static final Set<String> FORMS = Set.of("8-K", "10-Q", "10-K", "20-F", "6-K", "DEF 14A", "S-1", "424B4");
    private static final long TICKER_TTL_HOURS = 24;

    private final RadarHttp http;
    private final SourceFetcher fetcher;
    private final AiRadarProperties props;

    private final Map<String, String> tickerToCik = new ConcurrentHashMap<>();
    private volatile LocalDateTime tickersLoaded;

    /** Recent periodic and current reports of one company, by ticker (NVDA, MSFT, ...) . */
    public JSONObject secCompany(String ticker, int limit) {
        if (StringUtils.isBlank(ticker)) {
            throw new IllegalArgumentException("ticker 不能为空，例如 NVDA / MSFT / BABA");
        }
        String cik = cik(ticker.trim().toUpperCase(Locale.ROOT));
        JSONObject sub = JSON.parseObject(http.get("https://data.sec.gov/submissions/CIK" + StringUtils.leftPad(cik, 10, '0') + ".json",
                Map.of("User-Agent", props.getSecUserAgent(), "Accept", "application/json"), false).text());
        JSONObject recent = sub.getJSONObject("filings").getJSONObject("recent");
        JSONArray forms = recent.getJSONArray("form");
        JSONArray out = new JSONArray();
        for (int i = 0; i < forms.size() && out.size() < Math.max(1, Math.min(limit, 30)); i++) {
            String form = forms.getString(i);
            if (!FORMS.contains(form)) {
                continue;
            }
            String adsh = recent.getJSONArray("accessionNumber").getString(i);
            String doc = recent.getJSONArray("primaryDocument").getString(i);
            out.add(new JSONObject()
                    .fluentPut("form", form)
                    .fluentPut("filed", recent.getJSONArray("filingDate").getString(i))
                    .fluentPut("period", recent.getJSONArray("reportDate").getString(i))
                    .fluentPut("items", recent.getJSONArray("items") == null ? null : recent.getJSONArray("items").getString(i))
                    .fluentPut("description", recent.getJSONArray("primaryDocDescription") == null ? null
                            : recent.getJSONArray("primaryDocDescription").getString(i))
                    .fluentPut("url", "https://www.sec.gov/Archives/edgar/data/" + cik + "/" + adsh.replace("-", "") + "/" + doc));
        }
        return new JSONObject().fluentPut("company", sub.getString("name"))
                .fluentPut("tickers", sub.getJSONArray("tickers"))
                .fluentPut("cik", cik)
                .fluentPut("filings", out)
                .fluentPut("how", "8-K 的 Item 2.02 是业绩公告（附件 EX-99.1 是新闻稿），10-Q / 10-K 的 MD&A 部分写 AI 投入与收入；用 ai_radar_feed 的 read 读原文。");
    }

    public List<SourceFetcher.Fetched> secSearch(String phrases, int days, int limit) {
        return fetcher.secSearch(phrases, Math.max(1, Math.min(days, 90)), Math.max(1, Math.min(limit, 40)));
    }

    public List<SourceFetcher.Fetched> cninfo(List<String> keywords, int days, int limit) {
        return fetcher.cninfo(keywords, Math.max(1, Math.min(days, 90)), Math.max(1, Math.min(limit, 40)));
    }

    private String cik(String ticker) {
        if (tickersLoaded == null || tickersLoaded.isBefore(LocalDateTime.now().minusHours(TICKER_TTL_HOURS))) {
            JSONObject all = JSON.parseObject(http.get("https://www.sec.gov/files/company_tickers.json",
                    Map.of("User-Agent", props.getSecUserAgent(), "Accept", "application/json"), false).text());
            for (String k : all.keySet()) {
                JSONObject o = all.getJSONObject(k);
                tickerToCik.put(o.getString("ticker").toUpperCase(Locale.ROOT), o.getString("cik_str"));
            }
            tickersLoaded = LocalDateTime.now();
            log.info("SEC tickers loaded, count={}", tickerToCik.size());
        }
        String cik = tickerToCik.get(ticker);
        if (cik == null) {
            throw new IllegalArgumentException("SEC 没有这个代码：" + ticker + "（只覆盖在美国上市并向 SEC 报送的公司）");
        }
        return cik;
    }
}

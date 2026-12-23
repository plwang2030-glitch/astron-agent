# AI 前沿情报主编：信息整合智能体

帮 AI 科技博主每天获取并整合最前沿的 AI 信息。设计依据一个判断：**信源本身不稀缺，稀缺的是别人拿不到的那部分**。所以先按“独占性”把信息分三层，再决定每一层怎么取、怎么用。

| 层级 | 是什么 | 系统怎么处理 |
|---|---|---|
| 一手 | 只有你能拿到：工作现场、销售客户原话、同行群、云厂商架构师、招聘面试 | 只来自你本人。系统提供“一手素材本”，每周提醒写一条，智能体绝不代写 |
| 二手 | 要加工才能看懂的原始材料：论文、官方发布、开源仓库、财报公告、招标、JD、报告、政策原文 | 日报和文章的论据只用这一层；工具可直接读网页和 PDF 原文 |
| 三手 | 已经被媒体写成文章的内容 | 只当线索。引用前按“溯源核验”找到二手原文，找不到的放进“待核验线索” |

## 智能体团队

由 `.local-dev/setup_ai_radar_team.py` 通过平台 API 创建（技能在 `.local-dev/skills/ai-*`）：

| 智能体 | 负责 | 技能 |
|---|---|---|
| AI 前沿情报主编（负责人，botId 33） | 分派、汇总、核验、写日报 | 每日 AI 前沿简报、信息分级与溯源核验 |
| 技术前沿研究员 | 论文、开源、官方发布、工程实践、Newsletter | 技术前沿扫描 |
| 企业落地分析师 | 财报与公告、招投标、招聘 JD、云厂商案例、咨询报告、大会 | 企业落地情报 |
| 政策与资本观察员 | 政策标准、融资并购、美股 AI 公司业绩 | 政策与资本追踪 |
| 选题与一手素材编辑 | 一句话线索、一手记录、周日选题库 | 选题库与一手素材 |

每个研究员也挂了“信息分级与溯源核验”技能。所有成员开启内置工具组 `ai_radar`（配置页「AI 情报工具」开关），并有平台自带的 `web_search`。

## 每天怎么运转

| 时间 | 做什么 |
|---|---|
| 06:05–22:05 每 2 小时 | 采集全部内置信源，按 URL 去重入库，刷新 star / 点赞等指标 |
| 07:30 | 主编在后台分派三位研究员，写出当日日报，保存并发站内通知（点开是阅读页） |
| 周日 20:00 | 选题编辑整理本周线索进选题库，给出下周 3 个优先选题，检查一手记录 |
| 03:40 | 删除超过 60 天的条目 |

日报里链接过的条目会标为“已读”，第二天不再重复出现。“信源覆盖”一节由系统按真实采集记录追加，不由模型编写；标题前的开场白也会被去掉。

联网搜到的内容（招标、政策、融资）没有链接可去重，靠两步兜住：`ai_radar_brief` 的 recent 返回前几份简报的 `coveredHeadlines`（按列表行提取的事件标题，自动排除字段标签和选题建议段落），技能规定清单里的事件不得再进「今日三件事」，只有确有新进展才写进对应板块并标「（续 MM-DD）」。

对话里随时可以说：“今天的 AI 日报”（已生成则直接返回）、“这条新闻是真的吗”、“英伟达最新一季数据中心收入”、“记一条线索：……”、“记一下今天客户说的……”、“整理一下这周的选题”、“把推送关掉”、“加一个 RSS 订阅：……”。

## 信源

### 自动采集（官方接口优先）

| 板块 | 信源 | 接入方式 | 层级 |
|---|---|---|---|
| 论文 | Hugging Face Daily Papers | HF Hub REST API `/api/daily_papers` | 二手 |
| 开源 | GitHub Trending（今日） | 页面解析（GitHub 无 Trending API） | 二手 |
| 开源 | HF 热门模型、热门 Spaces | HF Hub REST API，按 trendingScore | 二手 |
| 官方发布 | OpenAI、Google DeepMind、Google AI | 官方 RSS | 二手 |
| 官方发布 | Anthropic、DeepSeek、Kimi | 官网新闻页链接列表（无 RSS），读每篇的标题和发布时间 | 二手 |
| 官方发布 | 国产大模型开源发布：通义、DeepSeek、月之暗面、智谱、MiniMax、腾讯、百度、字节 Seed、阶跃、小米、书生 | HF Hub REST API，按官方组织账号的最新模型 | 二手 |
| 官方发布 | 海外大厂开源发布：Meta、Google、Mistral、NVIDIA、Microsoft、OpenAI、Ai2、Apple | 同上 | 二手 |
| 工程实践 | Simon Willison、Latent Space | Atom / RSS | 三手 |
| Newsletter | Import AI、TLDR AI | RSS | 三手 |
| Newsletter | The Batch（吴恩达） | 官网期刊页链接列表 | 三手 |
| 中文媒体 | 量子位、InfoQ 中文 | RSS | 三手 |
| 企业落地 | SEC EDGAR 全文检索（"generative AI"、"AI agents"、"agentic AI"） | SEC 官方 efts 接口 | 二手 |
| 企业落地 | 巨潮资讯公告（大模型、智能体、AI 智能体、算力） | 巨潮官网检索接口 | 二手 |

另外可按需调用：SEC 公司披露（`data.sec.gov/submissions`，按美股代码）、巨潮任意关键词、任意网页或 PDF 原文读取。

读长文件（10-Q、10-K、公告 PDF 动辄上百万字）必须带 `find` 关键词：工具只返回关键词前后的段落，不传就只能拿到封面。访问 sec.gov 时系统会自动换成 SEC 要求的声明式 User-Agent（浏览器 UA 会被 403）。

用户可通过对话添加自己的 RSS 订阅（只允许公网地址，添加时会先试读一次）。

### 用联网搜索覆盖（没有可用接口）

| 信源 | 原因 |
|---|---|
| 机器之心、新智元、36氪 | 无公开 RSS（新智元只在公众号） |
| 中国政府采购网、企查查招投标 | 检索接口有频率限制，直接请求会被拒 |
| Boss 直聘、猎聘 | 平台禁止抓取 |
| 阿里云、华为云、火山引擎客户案例 | 无接口 |
| 麦肯锡、Gartner、IDC、BCG、埃森哲 | 报告为 PDF 或需登录 |
| 工信部、网信办、各省经信局、信通院 | 页面结构不稳定；以 site: 搜索原文 |
| IT桔子、烯牛数据 | 需付费账号 |
| alphaXiv 热榜、通义 / 智谱官网博客 | 动态页面，无接口；用 HF 官方账号和 Daily Papers 代替 |
| 业绩电话会纪要 | 没有免费官方接口；搜公司投资者关系页 |

## 代码位置

全部在 `console/backend/hub`，不涉及 core 服务、Kafka：

```
service/airadar/
  SourceCatalog        内置信源清单（层级、分类、接入方式）
  SourceFetcher        各类信源的读取：RSS/Atom、新闻页、HF Hub API、GitHub Trending、SEC、巨潮
  RadarHttp            HTTP：逐跳检查重定向、大小限制、用户给的地址只允许公网
  RadarCollector       并行采集、按 URL 去重入库、信源健康状态、已读标记
  ArticleReader        读原文：网页正文（jsoup）、PDF（PDFBox）
  FilingService        SEC 公司披露、SEC 全文检索、巨潮公告
  RadarNotebookService 线索 / 一手记录 / 选题
  RadarBriefingService 日报与周报：后台运行团队、保存、生成阅读页（commonmark）、通知
  RadarSubscriptionService 每用户设置与自定义 RSS
  RadarToolFactory     工具组 ai_radar：ai_radar_feed / ai_radar_filings / ai_radar_note / ai_radar_brief
  AiRadarJob           定时任务（Redis 锁防多实例重复）
controller/airadar/AiRadarController   /ai-radar/** 控制台接口
db/migration/V1.67__add_ai_radar.sql    5 张表
```

新增依赖：`org.jsoup:jsoup:1.24.1`（网页正文提取）、`org.commonmark:commonmark` + `commonmark-ext-gfm-tables:0.33.0`（日报 Markdown 转阅读页，原始 HTML 会被转义）。

## 模型

5 个智能体都跑在**阿里百炼（DashScope）的 `qwen4-max`** 上，通过平台「模型管理」注册为自定义模型，走 OpenAI 兼容端点 `https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions`。

```bash
# 把 API Key 写进 .local-dev/secrets/bailian.key（权限 600，不进 git），然后：
.local-dev/venvs/pw/bin/python .local-dev/add_bailian_models.py
```

注册的三个模型：`qwen4-max`（旗舰，情报团队在用）、`qwen3.8-max`（备选）、`qwen3.8-flash`（便宜快速，适合路由）。Key 用平台 RSA 公钥加密后提交，和网页表单一致，不会明文落库。

百炼旗舰模型**默认开启思考**，不关的话每轮都会产生 reasoning token。`ChatModelFactory.thinkingBody` 已扩展：智能体的「深度思考」开关关闭时，对百炼端点发 `enable_thinking: false`（火山引擎发 `thinking: {type: disabled}`）。情报团队的 `deepThinking` 都是 0，所以思考是关的。

换模型只需改 `.local-dev/setup_ai_radar_team.py` 里的 `MODEL`，重跑脚本即可。

## 配置（环境变量）

| 变量 | 说明 |
|---|---|
| `AIRADAR_SEC_USER_AGENT` | SEC 要求 User-Agent 带调用方名称和联系邮箱，上线前改成真实邮箱 |
| `AIRADAR_DAILY_CRON` / `AIRADAR_WEEKLY_CRON` | 日报、周报时间，默认 `0 30 7 * * *`、`0 0 20 * * SUN` |
| `AIRADAR_JOB_ENABLED` | `false` 关闭全部定时任务 |
| `AIRADAR_BRIEFING_BUDGET_MINUTES` | 一次后台日报的时间上限，默认 20 分钟 |
| `AIRADAR_ALLOW_PRIVATE_URLS` | 仅本地测试：允许读取内网地址 |

## 控制台接口

| 接口 | 说明 |
|---|---|
| `GET /console-api/ai-radar/sources` | 信源清单与最近一次采集状态 |
| `POST /console-api/ai-radar/collect` | 立即采集 |
| `GET /console-api/ai-radar/briefings`、`GET .../briefings/{id}` | 日报 / 周报列表与正文 |
| `POST /console-api/ai-radar/briefings/run` `{"type":"DAILY"}` | 后台立即生成 |
| `GET /console-api/ai-radar/notes/week` | 本周线索、一手记录、选题 |
| `GET` / `POST /console-api/ai-radar/settings` | 推送开关、博主定位、关注重点、写日报的智能体 |

## 已知限制

- GitHub Trending、Anthropic / DeepSeek / Kimi / The Batch 新闻页靠页面解析，对方改版后条目会变少（采集结果里会显示），需要更新 `SourceCatalog` 里的匹配规则。
- 个别 RSS 偶发返回压缩或不完整内容（DeepMind 出现过）。系统会自动解压 gzip 并重试一次；仍失败时该信源记为未取到，并写进简报的「信源覆盖」。
- 同一事件的去重依赖模型遵守 `coveredHeadlines`。实测同一天内第三份日报已不再重复英伟达、Nano Banana 等条目，但仍可能把前一份的头条换个角度再写一次；跨天效果需要连续几天观察。
- 新闻页没有发布时间的条目，第一次采集时视为旧文；之后新出现的按“首次发现时间”记。
- InfoQ RSS 把北京时间标成 GMT，系统把未来时间一律校正为采集时间。
- 一次完整日报约 4–5 分钟（三位研究员并行约 2.5 分钟），周报约 1–1.5 分钟。模型单次输出有长度上限，技能把正文限制在 4500 字以内；系统会去掉标题前的开场白，并追加「信源覆盖」。
- 读原文失败时智能体会反复重试（曾因 SEC 403 导致单轮耗时 8 分钟）。`find` 用词不对时换说法，不要让它重试同一组参数。
- 招投标、招聘、政策依赖联网搜索的质量；结论以研究员读到的原文为准。

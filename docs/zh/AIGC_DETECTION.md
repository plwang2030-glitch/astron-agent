# AIGC 鉴伪：统一检测网关与多智能体

判断图片和视频是否由 AI 生成或经过换脸，给出 **可信 / 不可信 / 无法判定** 三档结论和判断依据。一套后端，三个入口：

| 入口 | 用户 | 形态 |
|---|---|---|
| 开放 API + 批量 + 回调 | 审核团队 | `/console-api/open-api/aigc/v1/**`，API Key 鉴权 |
| 上传文件 → PDF 检测报告 | 律所 / 公估 | 「AIGC 鉴伪中心」智能体团队，或控制台接口 |
| 网页对话，免费限次 | 个人 | 同一智能体，每人每天 `AIGC_FREE_DAILY_QUOTA` 次 |

## 调用链

```
前端对话（上传图片/视频）──► console-hub BotChatServiceImpl
  └─ 本轮上传文件的名称和 URL 追加到用户消息
     └─ Spring AI 智能体循环（负责人 + call_agent_* 专家）
        └─ aigc_detect 工具组（AigcToolFactory）
           └─ AigcDetectionService ──► 检测器（并行）
                ├─ ProvenanceMarkDetector：C2PA（c2patool）、GB 45438 隐式标识、IPTC/EXIF/生成参数、SynthID 提示
                ├─ AliyunAigcDetector：阿里云内容安全 aigcDetectorFull / videoAigcDetector（官方 SDK）
                ├─ TencentFaceSwapDetector：腾讯云 FaceID DetectAIFakeFaces（官方 SDK）
                └─ ModelEndpointDetector：自部署 Skyra / DeCoF 推理服务
           └─ AigcVerdictPolicy（固定规则）──► 三档结论
           └─ AigcReportService（PDFBox）──► PDF 报告（MinIO）

开放 API / 控制台 ──► AigcOpenApiController / AigcDetectController ──► 同一个 AigcDetectionService
批量任务 ──► AigcTaskService（后台线程 + HMAC 签名回调 + 重试）
```

各检测项对应的外部接口、SDK 版本、开源模型和接入状态见 [AIGC_DETECTION_PROVIDERS.md](./AIGC_DETECTION_PROVIDERS.md)。

全部在 `console/backend/hub`，不涉及 core 服务、Kafka 和鉴权中心；新增的 Redis 键前缀为 `aigc:quota:*`，MinIO 前缀为 `aigc-evidence/`、`aigc-reports/`。

## 智能体团队

由 `.local-dev/setup_aigc_team.py` 通过平台 API 创建（技能在 `.local-dev/skills/aigc-*`）：

| 智能体 | 职责 | 技能 |
|---|---|---|
| AIGC 鉴伪中心（负责人） | 送检、按用户类型路由、汇总 | AIGC 鉴伪工作流程 |
| 标识溯源分析师 | 读标识 | AIGC 标识溯源解读 |
| 换脸鉴别分析师 | 查换脸 | AI 换脸鉴别解读 |
| 全生成检测分析师 | 查全生成 | 全生成检测解读 |
| 鉴定报告专员 | 三档结论、PDF 报告、人工复核样本 | AIGC 检测报告出具 |

所有成员都开启内置工具组 `aigc_detect`（配置页「AIGC 鉴伪工具」开关）。开启后对话框出现图片 / 视频上传按钮。

工具：
- `aigc_media`：open 登记文件（同一用户同一文件 24 小时内复用记录）、get、list、quota、capabilities。
- `aigc_detect`：按维度检测（marks / faceswap / generation / all），已完成的检测项不重复调用。
- `aigc_verdict`：conclude（三档结论）、report（PDF）、review（人工复核，进入样本库）。

## 三档结论规则（AigcVerdictPolicy）

- **不可信**：任一检测项检出（C2PA / GB 45438 / IPTC 的 AI 声明、生成参数、腾讯云 High、模型分数 ≥ 高阈值）。
- **可信**：无可疑项，且有受信任的 C2PA 拍摄凭证（高），或 ≥2 项全生成检测未检出、或 1 项全生成 + 换脸检测未检出 / 不适用（中）。
- **无法判定**：只有可疑项、结果冲突或检测项不足。多个维度同时可疑时标注“倾向不可信”。

结论由规则计算，智能体只负责解读，同一组检测结果始终得到同一结论。

## 配置（环境变量）

| 变量 | 说明 |
|---|---|
| `AIGC_ALIYUN_ACCESS_KEY_ID` / `AIGC_ALIYUN_ACCESS_KEY_SECRET` / `AIGC_ALIYUN_REGION` | 阿里云内容安全增强版（cn-shanghai / cn-beijing），需开通 AIGC 检测服务 |
| `AIGC_TENCENT_SECRET_ID` / `AIGC_TENCENT_SECRET_KEY` | 腾讯云人脸核身（换脸甄别 DetectAIFakeFaces） |
| `AIGC_SKYRA_ENDPOINT` / `AIGC_DECOF_ENDPOINT`（及 `_API_KEY`） | 自部署模型推理服务地址 |
| `AIGC_FREE_DAILY_QUOTA` / `AIGC_UNLIMITED_UIDS` | 个人每日免费次数 / 不限次的用户 |
| `AIGC_C2PATOOL_PATH` / `AIGC_FFMPEG_PATH` / `AIGC_FFPROBE_PATH` | 外部工具路径 |
| `AIGC_REPORT_FONT_PATH` / `AIGC_REPORT_ISSUER` | 报告中文字体（TrueType .ttf/.ttc）/ 出具机构名称 |
| `AIGC_ALLOW_PRIVATE_URLS` / `AIGC_CALLBACK_ALLOW_PRIVATE` | 仅本地测试：允许内网下载地址 / 回调地址 |

未配置的检测项在结果中显示“未接入”，结论会据此降为“无法判定”，不会报错。

容器部署需要在 console-hub 镜像中安装：`ffmpeg`、`c2patool`（https://github.com/contentauth/c2pa-rs/releases）、中文 TrueType 字体（如 `fonts-wqy-microhei`）。

## 自部署模型接口约定

```
POST {endpoint}
Authorization: Bearer {apiKey}          # 可选
Content-Type: multipart/form-data       # file, mediaType(IMAGE|VIDEO), sha256, fileName

200 {"score": 0.93, "label": "fake", "explanation": "...", "artifacts": [{"type": "...", "time": "00:03"}], "modelVersion": "skyra-7b-2026.11"}
```

`score` 为 AI 生成概率；默认 ≥0.85 检出、≤0.2 未检出，可在 `astron.aigc.models[*]` 调整。用新出的国产视频模型样本更新模型时只需替换推理服务；人工复核记录可从 `GET /console-api/aigc-detect/samples/export` 导出（CSV，含证据副本地址和生成工具）。

## 开放 API

先在控制台创建 API Key：`POST /console-api/aigc-detect/api-keys {"name": "...", "dailyQuota": 0}`（Key 只显示一次）。

| 接口 | 说明 |
|---|---|
| `POST /console-api/open-api/aigc/v1/detect` `{"url","dataId","report":false}` | 同步检测一个公开 URL |
| `POST /console-api/open-api/aigc/v1/detect/upload`（multipart `file`） | 同步检测上传文件 |
| `POST /console-api/open-api/aigc/v1/tasks` `{"items":[{"url","dataId"}],"callbackUrl"}` | 批量（≤100），完成后回调 |
| `GET /console-api/open-api/aigc/v1/tasks/{taskId}` | 任务进度与结果 |
| `GET /console-api/open-api/aigc/v1/records/{id}` / `POST .../records/{id}/report` | 详情 / PDF 报告 |

鉴权头：`Authorization: Bearer aigc_...` 或 `X-Api-Key`。回调签名：

```
X-Aigc-Timestamp: <unix 秒>
X-Aigc-Signature: sha256=hex(HMAC-SHA256(callbackSecret, timestamp + "." + body))
```

回调失败按 10 秒、60 秒……重试，最多 3 次；服务重启后未完成的任务会继续处理。

## 已知限制

- SynthID 只能由 Google 检测（synthid.com），本系统只在疑似 Google 生成时提示人工复核。
- 元数据标识会被转码、截图清除；未检出标识不能证明真实。
- 腾讯云换脸甄别一次只检测一张人脸，视频超过 20 秒 / 10MB 时只送检开头片段。
- 单文件上限 100MB；批量任务的回调需要 API Key（用于签名）。
- 控制台暂未提供批量后台的页面，批量能力通过接口提供。

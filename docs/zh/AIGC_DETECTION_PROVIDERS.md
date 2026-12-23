# AIGC 鉴伪：外部服务、SDK 与模型清单

记录「AIGC 鉴伪中心」用到的每个外部接口、SDK、开源模型和工具，以及接入状态。整体设计见 [AIGC_DETECTION.md](./AIGC_DETECTION.md)。

记录时间：2026-12-01。

## 接入状态

| 检测维度 | 检测项 | 提供方 | 状态 |
|---|---|---|---|
| 读标识 | C2PA 内容凭证 | Content Authenticity Initiative（c2patool） | 已接入 |
| 读标识 | GB 45438 隐式标识、IPTC / EXIF、生成参数 | 自研本地解析 | 已接入 |
| 读标识 | 阿里云 AIGC 标识检测 | 阿里云内容安全增强版 | 代码完成，缺 AccessKey |
| 读标识 | SynthID 水印 | Google DeepMind | 不接入（无公开 API） |
| 查换脸 | 换脸甄别 | 腾讯云人脸核身 | 代码完成，缺 SecretId / SecretKey |
| 查全生成 | Skyra | 开源模型，自部署 | 待部署（需 GPU） |
| 查全生成 | DeCoF | 开源模型，自部署 | 待部署（需 GPU） |
| 查全生成 | 阿里云 AIGC 生成检测 | 阿里云内容安全增强版 | 代码完成，缺 AccessKey |

目前实际运行的只有本地的 C2PA 和元数据检测，不调用任何收费外部服务。阿里云和腾讯云的接入按官方 SDK 和文档编写，尚未用真实账号调通；拿到密钥后需要各测一次，确认返回字段与代码中的解析一致。

## 一、读标识

### 1. C2PA 内容凭证读取与签名校验

| 项 | 内容 |
|---|---|
| 提供方 | Content Authenticity Initiative（Adobe 牵头的开源项目） |
| 工具 | c2patool 0.29.0（基于 c2pa-rs 0.92），命令 `c2patool <文件>`，输出 JSON |
| 安装 | macOS `brew install c2patool`；Linux 从 https://github.com/contentauth/c2pa-rs/releases 下载 |
| 读取字段 | `manifests[*].assertions`（c2pa.actions 的 `digitalSourceType`）、`claim_generator_info`、`signature_info`、`validation_state`（Trusted / Valid / Invalid） |
| 代码 | `service/aigc/detector/ProvenanceMarkDetector.java` |
| 配置 | `AIGC_C2PATOOL_PATH`，默认 `c2patool` |

未安装 c2patool 时只能判断文件里有没有 C2PA 数据，无法读取声明和校验签名。

### 2. GB 45438 隐式标识、IPTC / EXIF 元数据、生成工具参数

| 项 | 内容 |
|---|---|
| 提供方 | 自研，不调外部接口 |
| 依据 | GB 45438-2025《网络安全技术 人工智能生成合成内容标识方法》（2025-09-01 起强制实施）；TC260 实践指南中的服务提供者编码规则 |
| 解析范围 | JPEG APPn / COM 段、PNG tEXt / zTXt / iTXt / eXIf / caBX 块、WebP RIFF 块、MP4 / MOV / HEIC 盒子、ffprobe 容器标签 |
| 识别内容 | XMP `TC260:AIGC`（命名空间 `http://www.tc260.org.cn/ns/AIGC/1.0/`）及元数据中的 `{"Label","ContentProducer","ProduceID",...}`；IPTC `DigitalSourceType`（trainedAlgorithmicMedia 等）；Stable Diffusion / ComfyUI / InvokeAI 参数；AI 工具名称 |
| 代码 | `service/aigc/detector/MetadataScanner.java` |

### 3. 阿里云 AIGC 标识检测与 AI 生成检测

一次调用同时产生两项结果：隐式标识（`aliyun_mark`，归读标识）和 AI 生成分类（`aliyun_aigc`，归查全生成）。

| 项 | 内容 |
|---|---|
| 提供方 | 阿里云内容安全增强版（AI Guardrails） |
| 图片接口 | `ImageModeration`，Service=`aigcDetectorFull`，ServiceParameters 中 `infoType=aigcData` |
| 视频接口 | `VideoModeration` 提交 + `VideoModerationResult` 轮询（Code 280 处理中、200 完成），Service=`videoAigcDetector` |
| 文件上传 | `DescribeUploadToken` 获取临时凭证，用 OSS SDK 上传，再以 `ossBucketName` / `ossObjectName` 送检；不需要本平台存储对公网开放 |
| 区域 / 域名 | `cn-shanghai` 或 `cn-beijing`（这两项服务只在这两个区域提供），`green-cip.<region>.aliyuncs.com` |
| 读取字段 | `Data.Result[].Label / Confidence`、`Data.RiskLevel`、`Data.Ext.AigcData.AIGC`；视频为 `FrameResult.FrameSummarys`、`Ext.AigcData.Result` |
| SDK | `com.aliyun:green20220302:3.7.0`、`com.aliyun.oss:aliyun-sdk-oss:3.18.5` |
| 代码 | `service/aigc/detector/AliyunAigcDetector.java` |
| 配置 | `AIGC_ALIYUN_ACCESS_KEY_ID`、`AIGC_ALIYUN_ACCESS_KEY_SECRET`、`AIGC_ALIYUN_REGION`、`AIGC_ALIYUN_VIDEO_WAIT_SECONDS`（默认 90） |
| 前提 | 开通内容安全增强版并启用 AIGC 检测服务；按调用量计费 |
| 文档 | https://help.aliyun.com/en/document_detail/2672918.html（图片）、https://help.aliyun.com/en/document_detail/2505810.html（视频）、https://help.aliyun.com/en/document_detail/2979119.html（AIGC 检测最佳实践） |

### 4. SynthID 水印

| 项 | 内容 |
|---|---|
| 提供方 | Google DeepMind |
| 现状 | 只有网页 synthid.com，没有面向本场景的公开检测 API（Vertex AI 的 Imagen 校验只针对 Imagen 图片且需 GCP 账号） |
| 本系统做法 | 不接入；C2PA 或元数据显示可能由 Google 生成时，提示用户到 synthid.com 人工复核 |

## 二、查换脸

### 腾讯云换脸甄别

| 项 | 内容 |
|---|---|
| 提供方 | 腾讯云人脸核身 FaceID（AI 人脸防护盾） |
| 接口 | `DetectAIFakeFaces`，Version `2018-03-01`，域名 `faceid.tencentcloudapi.com` |
| 输入 | `FaceInput`（Base64，≤10MB）+ `FaceInputType`（1 图片 jpg/png，2 视频 mp4/avi/flv/mov，≤20 秒）；一次只检测一张人脸 |
| 输出 | `AttackRiskLevel`（High / Mid / Low）、`AttackRiskDetailList[].Type` |
| 预处理 | 超限视频用 ffmpeg 截取开头 15 秒、720p H.264；非 jpg/png 图片转 JPEG |
| SDK | `com.tencentcloudapi:tencentcloud-sdk-java-faceid:3.2.64` |
| 代码 | `service/aigc/detector/TencentFaceSwapDetector.java` |
| 配置 | `AIGC_TENCENT_SECRET_ID`、`AIGC_TENCENT_SECRET_KEY`、`AIGC_TENCENT_ENDPOINT` |
| 前提 | 企业实名、申请开通人脸核身服务；接口限 5 次 / 秒 |
| 文档 | https://www.tencentcloud.com/document/api/1061/64467 、产品页 https://cloud.tencent.com/product/atdf |

## 三、查全生成

### 自部署开源模型

| 模型 | 说明 | 来源 |
|---|---|---|
| Skyra | 多模态大模型，识别人眼可见的生成伪迹并给出带时间点的解释（CVPR 2026） | https://github.com/JoeLeelyf/Skyra ，论文 arXiv:2512.15693 |
| DeCoF | 基于帧一致性的生成视频检测，学习跨生成方法的时间维度伪迹 | https://github.com/LongMa-2025/DeCoF ，论文 arXiv:2402.02085 |

两者都需要用 GPU 自行部署，并包装成以下 HTTP 接口：

```
POST {endpoint}
Authorization: Bearer {apiKey}          # 可选
Content-Type: multipart/form-data       # file, mediaType(IMAGE|VIDEO), sha256, fileName

200 {"score": 0.93, "label": "fake", "explanation": "...", "artifacts": [...], "modelVersion": "..."}
```

- `score` 是 AI 生成概率；默认 ≥0.85 判检出，≤0.2 判未检出，可在 `astron.aigc.models[*]` 调整阈值和适用媒体类型（默认只用于视频）。
- 调用端用项目已有的 OkHttp，没有新增依赖。代码：`service/aigc/detector/ModelEndpointDetector.java`。
- 配置：`AIGC_SKYRA_ENDPOINT` / `AIGC_SKYRA_API_KEY`、`AIGC_DECOF_ENDPOINT` / `AIGC_DECOF_API_KEY`。
- 用新出的国产视频模型样本更新时只需替换推理服务；人工复核样本可从 `GET /console-api/aigc-detect/samples/export` 导出。

阿里云 AIGC 生成检测也属于这一维度，见第一节第 3 项。

## 四、驱动智能体的大模型

| 项 | 内容 |
|---|---|
| 模型 | `doubao-seed-2-1-pro-260915`（平台模型 modelId=1，火山引擎方舟） |
| 使用者 | AIGC 鉴伪中心及 4 个专家智能体，与「A股智能投研」团队相同 |
| 调用链路 | 平台现有的 Spring AI 智能体循环（`spring-ai-openai`），子智能体通过 `call_agent_*` 工具调用，技能通过 `read_skill_*` 读取；未另接模型 |

大模型只负责调度和解读，三档结论由 `AigcVerdictPolicy` 按固定规则计算。

## 五、辅助工具与库

| 用途 | 工具 / 库 | 配置 |
|---|---|---|
| 读取视频参数和容器标签 | ffprobe | `AIGC_FFPROBE_PATH` |
| 格式转换、截取视频片段、报告缩略图 | ffmpeg | `AIGC_FFMPEG_PATH` |
| 生成 PDF 报告 | Apache PDFBox 3.0.8（`org.apache.pdfbox:pdfbox`） | — |
| 报告中文字体 | macOS STHeiti；Linux 用 wqy-microhei 等 TrueType 字体（.ttf / .ttc） | `AIGC_REPORT_FONT_PATH` |
| 证据副本与报告存储 | 平台现有 MinIO（前缀 `aigc-evidence/`、`aigc-reports/`） | 沿用 `OSS_*` |
| 每日次数统计 | 平台现有 Redis（键前缀 `aigc:quota:`） | 沿用 Redis 配置 |

容器部署需要在 console-hub 镜像中安装 ffmpeg、c2patool 和一款中文 TrueType 字体。

## 六、依赖版本位置

SDK 版本在 `console/backend/pom.xml` 的 `<properties>` 中统一管理：

```xml
<tencentcloud-faceid.version>3.2.64</tencentcloud-faceid.version>
<aliyun-green.version>3.7.0</aliyun-green.version>
<aliyun-oss.version>3.18.5</aliyun-oss.version>
<pdfbox.version>3.0.8</pdfbox.version>
```

`console/backend/hub/pom.xml` 引用这四个依赖，不写版本号。

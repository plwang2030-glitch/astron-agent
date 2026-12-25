# Personal Agent 多模型协作与质量门禁

## 目标

该能力用于缩小单一模型在复杂规划、研究、编码和高风险决策中的稳定性差距。它不假设任何模型天然更强，也不通过简单多数投票决定答案。

系统使用以下闭环：

```text
任务契约
  -> 服务端风险下限
  -> 不同模型独立求解
  -> 导入真实子 Agent 结果
  -> 主张级工具核验
  -> 反方审查
  -> 服务端质量门禁
  -> 综合建议或阻断
  -> 用户记录实际结果
  -> 更新模型领域评分
```

## 模型来源

多模型候选复用平台现有子 Agent：

1. 为 Personal Agent 添加两个或更多子 Agent。
2. 子 Agent 应配置不同模型系列，例如 Qwen、DeepSeek、Kimi、Seed。
3. 为子 Agent 配置明确且互补的职责，例如研究、方案、代码、批判和风险。
4. 主 Agent 继续使用自己配置的模型作为协调器和综合器。

系统不会直接读取或保存模型密钥，也不会绕过平台现有模型授权。

## 防伪机制

`personal_collaboration` 不接受主模型直接提交候选答案。候选只能从本轮 `SubAgentToolFactory` 实际完成的团队结果导入，并必须携带：

- 子 Agent botId
- Agent 名称
- 实际 modelKey
- 调用耗时
- 运行时创建时间

普通共享笔记、没有运行时来源的内容，以及协作任务创建前的旧结果不能成为候选。一个聊天请求同时只能存在一个活动协作任务，每条运行时结果都绑定该 `deliberationId`，其他任务的结果不能交叉导入。协作任务开始后进入独立候选收集阶段：自动注入共享区和 `team_board_read` 都会隐藏其他专家结果，直到达到所需的不同模型数量，因此后调用的求解专家不能锚定前一个候选。候选达到要求后才进入 CRITIC 阶段；批判任务必须用 `#candidateId` 或准确专家名指向一个具体 SOLVER，系统同时保存实际委派任务、CRITIC 候选和目标候选。一般风险分析或没有明确目标的回答不能满足反方审查门禁。

## 风险等级

服务端会根据任务内容提高风险等级，模型只能请求更高风险，不能降低服务端识别出的风险。

| 风险 | 最少不同模型 | 最少工具核验 | 反方审查 | 最终状态 |
|---|---:|---:|---|---|
| LOW | 1 | 0 | 可选 | PASSED |
| MEDIUM | 2 | 1 | 必需 | PASSED 或 BLOCKED |
| HIGH | 2 | 2 | 必需 | HUMAN_REQUIRED 或 BLOCKED |
| CRITICAL | 3 | 3 | 必需 | HUMAN_REQUIRED 或 BLOCKED |

医疗、法律、投资、支付、凭据、生产部署、删除数据和发送外部消息等任务至少为 HIGH。生命安全和生产删库等不可逆任务至少为 CRITICAL。

## 核验类型

- `SOURCE`：官方资料或一手数据
- `CALCULATION`：程序或计算工具
- `TEST`：编译、单元测试、静态分析或可重复实验
- `CRITIQUE`：真实批判 Agent 候选提出的反例和风险
- `CONSISTENCY`：候选之间的约束和数字一致性

`SOURCE/CALCULATION/TEST` 只有绑定本轮明确标记为成功的工具调用之精确 `evidenceTraceId + toolName` 时才能计为 `VERIFIED`。没有显式 `success=true` 的旧 trace、失败调用、返回结构化 `error` 的插件/工作流、Personal Agent 自身工具和子 Agent 调用都不能成为证据。每个 trace 在请求上下文中先原子 reserve，数据库写入成功后才 commit，失败则 release；并行核验不能同时占用同一 trace。数据库对 `evidenceTraceId` 建立全局唯一约束，跨协作任务也不能复用。核验主张必须是该次工具输出中出现的原文片段，系统保存实际输入和输出且不接受主模型覆盖。`CRITIQUE` 必须关联一个由运行时在明确反方/风险任务中标记为 `CRITIC` 的真实候选，系统直接使用候选原文，主模型不能代写批判内容。

## 门禁结果

- `BLOCKED`：候选、核验、批判不足，或仍存在冲突。不得宣称形成可靠共识。
- `PASSED`：低、中风险质量要求满足，可以综合回答。
- `HUMAN_REQUIRED`：质量要求满足，但风险较高。工作台必须由已认证的 Agent 所有者填写批准意见；批准身份和时间持久化后，系统才允许在同一事务中写入最终决策。

门禁通过后状态从 `OPEN` 原子变为 `GATED`，后续不能再追加候选、证据或冲突；最终决策写入和 `GATED → COMPLETED` 使用同一事务及条件更新。任何门禁失败、重复完成或并发竞争都会回滚 Agent 生成的决策。

门禁检查不同 `modelKey` 的 SOLVER 数量，不把同一模型的多个 Agent 或 CRITIC 当作多个独立求解候选。Agent 通过 `personal_decision` 写入建议时，服务端会综合 question、recommendation、chosenOption、rationale 和 evidence 重新判定风险；MEDIUM、HIGH、CRITICAL 必须携带已经门禁通过的 `deliberationId`，并且决策风险不能高于协作任务风险。省略协作 ID 的直接写入只允许 LOW 风险。

## 动态模型路由

用户记录决策实际结果后，系统只更新最终选中候选的领域评分：

- POSITIVE：成功
- MIXED：部分成功
- NEGATIVE：失败
- UNKNOWN：不更新模型评分

路由时使用带先验收缩的评分：

```text
calibratedScore = (累计实际得分 + 2.0) / (复盘次数 + 4)
```

这等价于加入四次平均为 0.5 的先验观察，防止只成功一次的新模型立即超过经过多次真实结果验证的模型。

模型评分只来自用户记录的实际结果，Agent 不能给自己加分。用户结果事务提交后，监听器使用独立的 `REQUIRES_NEW` 事务维护评分，避免加入已经完成的事务而丢失写入。评分更新使用 MySQL `INSERT ... ON DUPLICATE KEY UPDATE` 原子累加，多个结果并发写入时不会依赖事务快照重试。

## 数据表

迁移：

- `V1.65.2__add_personal_agent_collaboration.sql`
- `V1.65.3__add_personal_agent_deliberation_clock.sql`（使用服务端 epoch 时间绑定本次请求结果，避免时区和数据库时间精度影响）
- `V1.65.4__harden_personal_agent_collaboration.sql`（一次性证据 trace 唯一约束和高风险用户审批记录）
- `V1.65.5__add_personal_agent_candidate_role.sql`（由运行时分配 SOLVER/CRITIC 阶段角色）
- `V1.65.6__bind_personal_agent_critiques.sql`（保存实际批判任务并绑定被挑战的 SOLVER 候选）
- `V1.65.7__make_personal_agent_trace_global.sql`（全局唯一 trace 约束，阻止跨协作任务复用证据）

- `personal_agent_deliberation`
- `personal_agent_candidate`
- `personal_agent_verification`
- `personal_agent_model_score`

删除 Agent 或用户在 Personal Agent 档案页永久清除数据时，这些表也会一起清除。

## API 与工具

管理 API：

```text
GET  /personal-agent/collaboration/overview?botId={botId}
POST /personal-agent/collaboration/{deliberationId}/approve?botId={botId}
```

模型工具：`personal_collaboration`

动作：

- `start`
- `import_candidates`
- `evidence_catalog`
- `verify`
- `gate`

最终决策通过 `personal_decision` 的 `deliberationId` 和 `selectedCandidateId` 关联协作记录。

## 验证

测试覆盖：

- 服务端提高风险等级
- 无运行时来源的候选被拒绝
- 旧团队结果被拒绝
- 同一模型不能充当多个独立模型
- VERIFIED 证据必须绑定成功工具 trace
- 未解决冲突阻断门禁
- 高风险任务要求人工确认
- 结果反馈只更新选中模型
- 贝叶斯收缩后的领域模型排序
- MySQL 迁移、真实 Mapper、并发审批和事务回滚
- 前端模型评分、候选与证据渲染

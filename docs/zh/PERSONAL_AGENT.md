# Personal Agent

## 定位

Personal Agent 是用户私有的长期助手。它在普通独立 Agent 上增加个人档案、目标与任务、决策日志、实际结果和受控进化策略。

系统不把“自进化”实现为自主改代码或绕过权限。Agent 可以基于反馈生成候选策略，但候选策略必须由已认证的 Agent 所有者批准后才会成为新版本。

## 调用链

```text
Personal Agent 工作台
    -> Console Backend /personal-agent/*
    -> 用户和 Bot 所有权校验
    -> MySQL 结构化状态

正式聊天
    -> BotChatServiceImpl
    -> 注入用户编辑的档案和已批准策略
    -> AgentMemoryRuntimeService（可选 Mem0 语义记忆）
    -> SpringAiAgentChatService
    -> PersonalAgentToolFactory
    -> 读取不可信个人数据 / 新建目标 / 追加决策 / 创建进化提案
```

Personal Agent 目前只支持用户本人拥有、位于个人空间、类型为普通系统 Agent 的 Bot。Workflow Bot、Talk Bot、团队空间 Bot、市场 Bot、调试会话和被调用的子 Agent 不会获得 Personal Agent 写权限。

## 数据边界

| 数据 | 存储 | 是否进入 system message |
|---|---|---|
| 用户编辑的个人档案 | MySQL | 是 |
| 用户批准的策略版本 | MySQL | 是 |
| 目标、任务、决策和实际结果 | MySQL | 否，只能作为标记为不可信的工具数据读取 |
| 待审核进化策略正文 | MySQL | 否 |
| 对话语义记忆 | 可选 Mem0 | 按现有记忆设置检索 |

不要把密码、API Key、证件原文或其他秘密写入个人档案。

## 权限和进化门禁

- 所有查询和更新均使用服务端认证 UID 与 Bot ID 双重限定。
- 激活时只允许本人拥有的个人空间普通 Agent。
- REST 请求不能声明 `source`、`requester` 或 `evaluatedBy`，来源由服务端调用入口确定。
- 激活和普通 Agent 配置保存使用同一把用户级分布式锁；普通配置保存会在服务端保留已经启用的 `personal_agent` 标记，避免旧页面或并发保存静默关闭能力。
- Agent 工具只能新建目标/任务、追加决策和创建进化提案。
- Agent 工具不能修改既有目标、记录实际结果、批准或拒绝进化提案。
- 重新生成回答只能读取已经注入的批准上下文，不能再次执行 Personal Agent 写工具。
- 调试会话和子 Agent 不会获得 Personal Agent 工具。
- 批准提案时校验其基础版本必须仍是当前版本，并在同一事务中退役旧版本、创建新版本和关闭提案。
- 数据库唯一约束确保一个用户的一个 Bot 只有一个活动策略版本。
- 候选策略正文最多 3000 个字符。运行时先放入完整的已批准策略，再加入经过长度限制的个人档案字段；工具结果始终保持合法 JSON，不会从序列化文本中间截断。

## 数据表

迁移文件：`console/backend/hub/src/main/resources/db/migration/V1.65.1__add_personal_agent.sql`

- `personal_agent_profile`
- `personal_agent_work_item`
- `personal_agent_decision`
- `personal_agent_outcome`
- `personal_agent_policy_version`
- `personal_agent_evolution_proposal`

版本使用 `V1.65.1`，以便与另一个工作区中尚未提交的 `V1.66` 和 `V1.67` 迁移顺序兼容。

## API

```text
GET  /personal-agent/bots
POST /personal-agent/bots/{botId}/activate
GET  /personal-agent/overview?botId={botId}
PUT  /personal-agent/profile
POST /personal-agent/work-items
PUT  /personal-agent/work-items/{id}
POST /personal-agent/decisions
POST /personal-agent/decisions/{id}/outcome
POST /personal-agent/proposals
POST /personal-agent/proposals/{id}/approve?botId={botId}
POST /personal-agent/proposals/{id}/reject?botId={botId}
```

UID 不接受客户端输入，由 `RequestContextUtil` 从认证上下文获取。

## 使用方法

1. 创建一个普通个人 Agent。
2. 打开侧边栏的 **Personal Agent**。
3. 选择 Agent 并点击启用。
4. 填写个人档案、价值观、偏好和约束。
5. 在目标、决策和进化页面管理长期状态。
6. 点击“开始对话”进入原有聊天页面。

普通 Agent 配置页会保留 `personal_agent` 内置能力标记，不会因为再次保存 Agent 配置而静默关闭。

## 验证

后端使用 Java 21：

```sh
cd console/backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH \
mvn -pl hub -am -Dtest='PersonalAgent*Test' -Dsurefire.failIfNoSpecifiedTests=false test
```

前端：

```sh
cd console/frontend
npm run type-check
npm run build
```

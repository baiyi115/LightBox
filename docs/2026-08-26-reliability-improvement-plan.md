# LightBox 可靠性提升计划

日期：2026-08-26

## 1. 目标

把 LightBox 从“功能完整的个人知识库”提升为“具备可靠异步处理、可恢复 Agent 执行和可验证工程能力的 AI 知识工作区”。

本计划不追求更多页面或更多技术组件，而是解决三个关键问题：

1. 笔记保存后的搜索同步与 AI 处理不能依赖进程内线程池，应用崩溃后任务会丢失。
2. Agent 执行过程目前主要在 JVM 内存中流转，缺少持久化状态、事件序和断线恢复能力。
3. 项目已有大量可靠性设计，但缺少指标、故障演练和压测结果作为证据。

## 2. 现状与关键缺口

### 2.1 已有基础

- Agent 会话和消息已持久化到 MySQL，支持上下文预算、工具调用、SSE 和用户确认写操作。
- AI 管线已有 Redis 幂等键、执行锁、重试、退避和死信记录。
- 搜索已有 Elasticsearch 代码和 MySQL 降级路径。
- 已有 Redis 缓存、缓存击穿保护、JWT 黑名单、接口限流和演示沙箱。
- 已有 54 个测试文件、CI 和后端/前端构建。

### 2.2 主要缺口

- `NoteMutationSideEffects` 通过 `AfterCommitExecutor` 在事务提交后直接执行任务；进程崩溃时任务可能丢失。
- `AIPipelineService` 的幂等和锁依赖 Redis；Redis 不可用时任务只能尽力执行。
- `AgentService` 使用 JVM 内 `ConcurrentHashMap` 阻止同一会话并发，多实例部署时无效。
- Agent 事件没有持久化序号，SSE 断线后无法恢复。
- Agent 待确认操作只存在 Redis，TTL 过期后审批上下文丢失。
- 搜索索引同步失败只有日志，没有积压、重试、状态和指标。
- Docker Compose 中没有 Elasticsearch，但代码和依赖中存在 Elasticsearch。
- 缺少 P95 耗时、缓存命中率、任务积压、Agent 工具失败率等可观测数据。

## 3. 非目标

以下内容不在本计划范围内：

- 微服务拆分。
- 引入 Kafka、RabbitMQ 等独立消息队列。
- 直接引入向量数据库和 Embedding。
- 多人实时协作、CRDT 或 OT。
- 替换 Vditor 编辑器。
- 增加大量 Agent 写工具。
- 全面重构前端视觉。
- 为“看起来高级”而增加的分布式组件。

## 4. P1：可靠异步任务系统

### 4.1 目标

把“笔记变更后的搜索同步、搜索删除、AI 管线”改为可持久化、可重试、可恢复、可观测的事务性任务。

### 4.2 数据结构

新增 Flyway 迁移 `V3__async_task.sql`：

```sql
CREATE TABLE IF NOT EXISTS `async_task` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `task_type` VARCHAR(48) NOT NULL,
  `aggregate_type` VARCHAR(48) NOT NULL,
  `aggregate_id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL,
  `payload_json` JSON NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `fingerprint` VARCHAR(64) DEFAULT NULL,
  `attempts` INT NOT NULL DEFAULT 0,
  `max_attempts` INT NOT NULL DEFAULT 5,
  `next_run_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `last_error` VARCHAR(1024) DEFAULT NULL,
  `lease_token` VARCHAR(64) DEFAULT NULL,
  `leased_until` DATETIME(3) DEFAULT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_async_task_status_next` (`status`, `next_run_at`, `id`),
  KEY `idx_async_task_aggregate` (`aggregate_type`, `aggregate_id`, `status`),
  KEY `idx_async_task_user_status` (`user_id`, `status`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

任务状态：

- `PENDING`
- `RUNNING`
- `RETRY_WAIT`
- `SUCCEEDED`
- `DEAD`

为保持与 `sql/lightbox.sql` 的一致性，`sql/lightbox.sql` 也应同步追加同一建表语句。

### 4.3 新增后端组件

新增包 `service/async`：

- `AsyncTaskEntity`
- `AsyncTaskMapper`
- `AsyncTaskEnqueuer`
- `AsyncTaskWorker`
- `AsyncTaskHandler` 接口
- `AsyncTaskProperties`
- `NoteSearchSyncHandler`
- `NoteSearchDeleteHandler`
- `AiPipelineHandler`

### 4.4 事务内入队

- `NoteMutationSideEffects` 在笔记事务内调用 `AsyncTaskEnqueuer`。
- 搜索同步、搜索删除、AI 管线分别写入 `async_task`。
- 缓存淘汰保持当前 after-commit 方式，因为缓存可以允许短时间过期，不需要持久任务。
- Demo 隔离工作区仍然跳过搜索和 AI 任务。

### 4.5 同类型任务合并

同一笔记连续保存时，避免产生无限堆积：

- 对相同 `aggregate_type + aggregate_id + task_type` 且状态为 `PENDING/RETRY_WAIT` 的任务执行 upsert，更新 `payload_json`、`fingerprint`、`attempts` 和 `next_run_at`。
- 如果任务正在 `RUNNING`，则插入一条新的 `PENDING`，由 Worker 在下次轮询时处理。
- AI 任务使用内容 fingerprint；执行时若任务 fingerprint 与当前笔记不一致，标记为过期并跳过。

### 4.6 Worker 与租约

- `AsyncTaskWorker` 使用 `@Scheduled` 轮询。
- 批量拉取 `PENDING` 和租约过期的 `RUNNING` 任务。
- 使用条件更新领取任务，只有领取成功的实例才执行：

```sql
UPDATE async_task
SET status = 'RUNNING',
    lease_token = #{leaseToken},
    leased_until = #{leasedUntil}
WHERE id = #{id}
  AND status = 'PENDING'
  AND next_run_at <= #{now}
```

- 执行成功必须携带 `lease_token` 完成，防止旧实例误完成。
- 失败时更新为 `RETRY_WAIT`，按指数退避设置 `next_run_at`。
- 超过 `max_attempts` 后更新为 `DEAD` 并记录 `last_error`。
- Redis 不可用时 Worker 仍能记录任务状态，AI 调用失败进入重试或死信。

### 4.7 行为变化

- `AIPipelineService` 增加同步入口，例如 `processNote(NoteEntity)`，由 Worker 调用；避免 Worker 内部再创建不可靠的线程池任务。
- `NoteSearchIndexOperations` 的失败日志改为由任务状态和指标承载，不再只打 warn。
- 保留现有 Redis 幂等键和锁作为额外去重，但不再作为唯一保障。

### 4.8 测试

- `AsyncTaskEnqueuerTest`：插入、upsert、Demo 隔离跳过。
- `AsyncTaskWorkerTest`：
  - 只领取到期的任务。
  - 两个实例同时领取同一任务时只有一个成功。
  - 租约过期后可被重新领取。
  - 重试次数达到上限后进入 `DEAD`。
  - 旧 fingerprint 任务被跳过。
  - 完成操作校验 `lease_token`。
- 更新 `NoteMutationSideEffectsTest`，从 `AfterCommitExecutor` 断言改为 `AsyncTaskEnqueuer` 断言。

### 4.9 验收标准

- 保存笔记后立即停止应用，重启后任务仍被执行。
- 连续快速保存同一笔记后，最终搜索和 AI 结果与最新内容一致。
- Worker 执行中崩溃后，任务能在租约过期后恢复。
- Redis 不可用时任务进入重试或死信，不静默丢失。
- `mvn test` 全绿，前端构建不受影响。

## 5. P2：Agent Run 状态机与断线恢复

### 5.1 目标

让 Agent 从“内存流程”变成“可持久化、可恢复、可审计的执行状态机”。

### 5.2 数据结构

新增 Flyway 迁移 `V4__agent_run_and_pending_action.sql`：

```sql
CREATE TABLE IF NOT EXISTS `agent_run` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `conversation_id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL,
  `status` VARCHAR(24) NOT NULL,
  `trigger_type` VARCHAR(24) NOT NULL DEFAULT 'CHAT',
  `input_query` TEXT,
  `current_note_id` BIGINT DEFAULT NULL,
  `error_message` VARCHAR(1024) DEFAULT NULL,
  `started_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `finished_at` DATETIME(3) DEFAULT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_agent_run_conversation` (`conversation_id`, `id`),
  KEY `idx_agent_run_user_status` (`user_id`, `status`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `agent_run_event` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `run_id` BIGINT NOT NULL,
  `seq` BIGINT NOT NULL,
  `event_type` VARCHAR(32) NOT NULL,
  `payload_json` JSON DEFAULT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_run_event_seq` (`run_id`, `seq`),
  KEY `idx_agent_run_event_run` (`run_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `agent_pending_action` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `action_id` VARCHAR(64) NOT NULL,
  `user_id` BIGINT NOT NULL,
  `conversation_id` BIGINT NOT NULL,
  `run_id` BIGINT DEFAULT NULL,
  `assistant_message_id` BIGINT DEFAULT NULL,
  `tool_call_id` VARCHAR(64) DEFAULT NULL,
  `action_type` VARCHAR(32) NOT NULL,
  `payload_json` JSON NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `expires_at` DATETIME(3) NOT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_pending_action_id` (`action_id`),
  KEY `idx_agent_pending_action_user_status` (`user_id`, `status`, `expires_at`),
  KEY `idx_agent_pending_action_conversation` (`conversation_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE `agent_conversation`
  ADD COLUMN `active_run_id` BIGINT DEFAULT NULL AFTER `status`,
  ADD KEY `idx_agent_conversation_active_run` (`active_run_id`);
```

`agent_run.status` 状态：

- `CREATED`
- `RUNNING`
- `WAITING_APPROVAL`
- `SUCCEEDED`
- `FAILED`
- `CANCELLED`

### 5.3 新增后端组件

- `AgentRunEntity`
- `AgentRunEventEntity`
- `AgentPendingActionEntity`
- `AgentRunMapper`
- `AgentRunEventMapper`
- `AgentPendingActionMapper`
- `AgentRunService`
- `AgentPendingActionService`

### 5.4 会话并发控制

把 JVM 内 `activeConversationRuns` 替换为数据库条件更新：

```sql
UPDATE agent_conversation
SET active_run_id = #{runId}
WHERE id = #{conversationId}
  AND user_id = #{userId}
  AND active_run_id IS NULL
```

只有更新成功的实例继续执行 Agent，其余请求返回并发错误。终端状态完成后清空 `active_run_id`。

### 5.5 事件持久化与 SSE 恢复

- `AgentService.execute` 创建 `agent_run`，并把每个 `AgentEvent` 写入 `agent_run_event`。
- 每个事件分配单调递增 `seq`。
- SSE 事件使用 `id` 字段携带 `seq`，事件数据中携带 `runId`。
- 新增恢复接口：

```text
GET /api/agent/runs/{runId}
GET /api/agent/runs/{runId}/events?afterSeq={seq}
```

- 前端 `streamAgentChat` 保留 `runId` 和最后收到的 `seq`；断线重连时先拉取缺失事件，再继续新请求。
- `readSse` 目前只解析 `data:`，需要同步解析 SSE `id:` 字段。

### 5.6 待确认操作持久化

- 创建待确认操作时，在数据库写入 `agent_pending_action`，同时保留 Redis 作为快速查询缓存。
- 审批和拒绝接口更新数据库状态，并追加 `agent_run_event`。
- Redis 中操作过期后，审批请求回落到数据库并给出明确结果。
- 应用重启后 `WAITING_APPROVAL` 状态和操作数据仍然可见。

### 5.7 启动清理

- 应用启动时扫描长时间 `RUNNING` 的 `agent_run`，标记为 `FAILED` 并清空 `active_run_id`。
- 过期 `agent_pending_action` 定时标记为 `EXPIRED`。

### 5.8 测试

- `AgentRunServiceTest`：
  - 状态转换合法性。
  - 事件 `seq` 单调递增。
  - 并发领取会话时只有一个成功。
  - 终端状态后释放 `active_run_id`。
  - 启动清理逻辑。
- `AgentPendingActionServiceTest`：
  - 审批幂等。
  - Redis 不可用时仍能查询数据库。
  - 过期操作标记。
- 更新 `AgentServiceTest` 和 `AgentControllerTest`。

### 5.9 验收标准

- 同一会话并发发起两次 Agent 请求时，只有一次成功。
- SSE 中断后，通过恢复接口可以拉取缺失事件。
- 应用重启后 Agent 运行状态和待确认操作仍可恢复。
- 审批和拒绝结果写入运行历史。
- `mvn test` 全绿，`npm run build` 通过。

## 6. P3：可观测性与故障演练

### 6.1 指标

在现有 Actuator 基础上补充自定义指标：

- `lightbox.async.task.enqueued`
- `lightbox.async.task.succeeded`
- `lightbox.async.task.failed`
- `lightbox.async.task.dead`
- `lightbox.async.task.lease_recovered`
- `lightbox.async.task.backlog`
- `lightbox.agent.run.started`
- `lightbox.agent.run.succeeded`
- `lightbox.agent.run.failed`
- `lightbox.agent.run.cancelled`
- `lightbox.agent.sse.first_token`
- `lightbox.search.fallback`
- `lightbox.search.query.time`
- `lightbox.cache.hit`
- `lightbox.cache.miss`
- `lightbox.demo.session.cleanup.time`
- `lightbox.demo.session.active`

`pom.xml` 增加 `micrometer-registry-prometheus`，并开放：

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,prometheus
```

### 6.2 验证场景

新增 `docs/verification/`，记录每次验证的命令、结果和结论：

1. 100 个并发搜索请求，记录 P50/P95 和错误率。
2. 20 个并发笔记保存，观察 `async_task` 积压和最终一致。
3. 笔记事务提交后立即停止应用，重启后确认任务完成。
4. 停止 Redis，确认任务不静默丢失，重试和死信正常。
5. 停止 Elasticsearch，确认搜索降级并记录 fallback 指标。
6. 同一会话并发 Agent 请求，确认只有一个执行。
7. SSE 中途断开，确认事件可恢复。
8. Demo 会话过期清理，确认只清理一次。

### 6.3 README 与 ROADMAP

- 更新 README 的可靠性说明、指标端点和验证结果摘要。
- 更新 ROADMAP 中的新阶段和完成状态。
- 不覆盖当前工作区中用户已有的未提交修改。

## 7. P4：搜索一致性决策

### 7.1 必须先解决的不一致

代码中存在 Elasticsearch，但 `docker-compose.yml` 不包含 Elasticsearch。这会让面试官质疑架构描述与实际部署不一致。

### 7.2 推荐方案

默认采用“补齐 Elasticsearch 本地环境”：

- 在 `docker-compose.yml` 增加单节点 Elasticsearch 8.x。
- 设置 `discovery.type=single-node`、健康检查、内存限制和持久卷。
- 更新 `.env.example` 和 README。
- 保留 MySQL 搜索降级。

如果后续发现本地无法运行 Elasticsearch，则选择“移除 Elasticsearch”方案，明确项目为 MySQL 关键词搜索，避免名不副实。

### 7.3 检索评估

新增 `docs/evaluation/`：

- 准备 20～30 条真实查询，标记期望命中的笔记。
- 分别记录 MySQL 关键词搜索和 Elasticsearch BM25 的 Recall@5、MRR 和 P95。
- 只有数据证明自然语言查询有显著提升时，才考虑混合检索或 rerank。

## 8. P5：Demo 沙箱与安全收尾

### 8.1 Demo 沙箱

保留现有功能，不扩展新后台页面，补强：

- 会话最大笔记数、最大正文大小和图片配额。
- 克隆超时、失败回滚和耗时指标。
- 多实例下清理任务的租约确认。
- 清理失败后的重试和告警。

### 8.2 安全审计

- `RateLimitAspect` 的 `X-Forwarded-For` 改为仅信任配置的代理。
- 图片上传校验真实 MIME、扩展名、文件大小和对象键。
- 分享 Token 增加限流和过期审计。
- 明确 JWT 黑名单在 Redis 不可用时的 fail-open/fail-closed 策略。
- Agent 写操作继续强制审批，并确认所有工具调用都在当前用户数据范围内。

## 9. 执行顺序

建议按以下顺序执行：

1. P0：确认当前 `mvn test` 和 `npm run build` 基线。
2. P1：可靠异步任务系统。
3. P2：Agent Run 状态机与断线恢复。
4. P3：可观测性、故障演练和文档。
5. P4：搜索一致性决策与评估。
6. P5：Demo 与安全收尾。

每个后端阶段完成后运行 `mvn test`，每个前端阶段完成后运行 `npm run build`，并更新 ROADMAP。

## 10. 面试叙事

完成 P1～P3 后，项目可以按以下主线介绍：

> LightBox 是一个 AI 知识工作区。笔记变更通过 Transactional Outbox 进入可恢复的异步任务，保证搜索索引和 AI 管线不因进程崩溃丢失；Agent 执行使用持久化状态机和事件序，支持并发保护、审批恢复和 SSE 断线续传；所有关键链路都有指标和故障演练结果。

这比“用了 Redis、Elasticsearch、SSE”更容易展示系统设计和故障处理能力。

## 11. 风险

- P1 会改动笔记保存后的副作用链路，需要重点回归自动保存、删除和 Demo 隔离。
- P2 会改动 Agent SSE 协议和前端解析，需要保留向后兼容字段。
- 本地 Docker 不可用时，P4 的 Elasticsearch 联调无法完成，可先做代码与文档，不宣称已联调。
- 当前工作区存在用户未提交修改，任何阶段都不得覆盖或回退这些内容。

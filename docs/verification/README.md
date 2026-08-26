# LightBox 可靠性与故障演练验证报告

本文档目录记录了 LightBox 在核心链路上的可靠性保障、故障注入演练以及可观测性指标验证方案。

## 验证场景概览

| 场景编号 | 场景名称 | 核心机制 | 故障注入方式 | 验证指标 |
| :--- | :--- | :--- | :--- | :--- |
| **01** | [搜索并发与降级验证](01-search-concurrency-and-fallback.md) | ES 原生搜索 + MySQL LIKE 降级 | 停止 ES 服务 / 模拟高并发检索 | `lightbox.search.fallback`<br>`lightbox.search.query.time` |
| **02** | [异步任务 Outbox 崩溃一致性验证](02-async-outbox-crash-consistency.md) | Transactional Outbox + 租约锁 | 事务提交后模拟进程 SIGKILL 重启 | `lightbox.async.task.enqueued`<br>`lightbox.async.task.succeeded`<br>`lightbox.async.task.lease_recovered` |
| **03** | [Redis 宕机与重试死信隔离验证](03-redis-down-retry-and-dead-letter.md) | DB 回退 + 指数退避重试 + 死信隔离 | 停止 Redis / 模拟下游持续失败 | `lightbox.async.task.failed`<br>`lightbox.async.task.dead`<br>`lightbox.cache.miss` |
| **04** | [Agent 并发锁与 SSE 断线恢复验证](04-agent-concurrency-and-sse-recovery.md) | DB 条件更新锁 + 单调递增事件序号 | 同一会话并发请求 / 模拟客户端中途断开 SSE | `lightbox.agent.run.started`<br>`lightbox.agent.run.succeeded`<br>`GET /api/agent/runs/{runId}/events?afterSeq={seq}` |
| **05** | [Demo 沙箱隔离与定时清理验证](05-demo-session-isolation-and-cleanup.md) | 沙箱数据隔离 + 幂等认领清理 | 模拟沙箱会话到期 / 触发定时清理任务 | `lightbox.demo.session.cleanup.time`<br>`lightbox.demo.session.active` |

## 可观测性指标端点

- Prometheus Metrics 端点: `GET /actuator/prometheus`
- Spring Actuator Metrics: `GET /actuator/metrics`
- 基础健康检查: `GET /actuator/health`

# 场景 04：Agent 并发锁与 SSE 断线恢复验证

## 1. 目标

验证在分布式或多实例环境下：
1. 基于 MySQL `active_run_id` 的乐观条件锁能有效拒绝同一会话的并发写操作。
2. 每个 AgentRun 产生具有单调递增 `seq` 序号的事件流，当客户端 SSE 中途断开重连时，可通过 `GET /api/agent/runs/{runId}/events?afterSeq={seq}` 接口拉取断线期间丢失的事件。

## 2. 演练设计与步骤

### 2.1 步骤 1：同一会话并发请求拦截

针对同一个 `conversationId` 同时并发发送两个 Agent 对话请求：

```bash
# 请求 A
curl -N -X POST http://localhost:8080/api/agent/conversations/1/chat \
  -H "Authorization: Bearer <TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"message":"请总结笔记 100"}' &

# 请求 B (并发)
curl -N -X POST http://localhost:8080/api/agent/conversations/1/chat \
  -H "Authorization: Bearer <TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"message":"请帮我规划明天的任务"}' &
```

**验证点**：
- 请求 A 抢占 `active_run_id` 成功，状态变为 `RUNNING` 并开始流式输出。
- 请求 B 条件更新失败，立即收到 HTTP 400 / 错误 SSE 事件（`This conversation is already generating a response`），防止同一会话状态机冲突。

### 2.2 步骤 2：SSE 断线模拟与重连恢复

1. 请求 A 接收到 `seq: 1` 和 `seq: 2` 事件后，客户端主动关闭连接（模拟网络断开）。
2. 服务端在后台继续推进 Agent 状态机，将后续事件（`seq: 3`, `seq: 4`, `SUCCEEDED`）持久化至 `agent_run_event` 表。
3. 客户端重新发起增量拉取请求：

```bash
curl http://localhost:8080/api/agent/runs/42/events?afterSeq=2 \
  -H "Authorization: Bearer <TOKEN>"
```

**验证点**：
- 返回 `seq > 2` 的所有未消费事件列表。
- 前端将补拉到的事件重放至 UI，会话恢复完整上下文与最终回答。

## 3. 指标观测项

- `lightbox.agent.run.started`: Agent Run 启动总数。
- `lightbox.agent.run.succeeded`: Agent Run 成功完成总数。
- `lightbox.agent.run.failed`: Agent Run 失败总数。

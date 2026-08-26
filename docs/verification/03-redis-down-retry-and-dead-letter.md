# 场景 03：Redis 宕机重试与死信隔离验证

## 1. 目标

验证当外部缓存或下游 AI 接口发生故障时：
1. 读请求自动回退到数据库，不导致整个服务阻断。
2. 异步任务采用指数退避算法进行重试（100ms -> 200ms -> 400ms...）。
3. 达到最大重试次数（`max_attempts`）后自动进入 `DEAD` 死信状态，记录 `last_error`，避免死循环阻塞 Worker 队列。

## 2. 演练设计与步骤

### 2.1 步骤 1：停用 Redis

```bash
docker compose stop redis
```

### 2.2 步骤 2：读接口验证 (缓存回退)

调用笔记列表与详情接口：

```bash
curl http://localhost:8080/api/notes -H "Authorization: Bearer <TOKEN>"
```

**验证点**：
- `NoteCacheService` 捕获 Redis 异常，记录告警日志并触发 `metrics.recordCacheMiss()`。
- 接口平稳直查 MySQL 并返回正确数据。

### 2.3 步骤 3：异常任务触发与死信隔离

构造一个下游持续异常的任务（如 AI 服务超时或不可达），触发 Worker 执行。

**观察与断言**：
1. 前 1~4 次失败，任务状态进入 `RETRY_WAIT`，`next_run_at` 按指数增长延迟。
2. 指标 `lightbox_async_task_failed_total` 持续递增。
3. 第 5 次执行失败后，`attempts >= max_attempts`，任务状态被标记为 `DEAD`，并写入 `last_error`。
4. 指标 `lightbox_async_task_dead_total` 递增。
5. Worker 继续处理后续其他正常的异步任务，队列未发生阻塞。

## 3. 指标观测项

- `lightbox.cache.miss`: 缓存未命中（或缓存故障回退）计数。
- `lightbox.async.task.failed`: 任务执行失败计数。
- `lightbox.async.task.dead`: 最终死信隔离计数。

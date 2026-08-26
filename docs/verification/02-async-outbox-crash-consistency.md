# 场景 02：异步任务 Outbox 崩溃一致性验证

## 1. 目标

验证笔记更新、删除产生的数据同步副作用采用 Transactional Outbox 模式后，即使在业务事务提交与异步执行之间发生应用进程崩溃（SIGKILL），任务依然不丢失并在系统重启后恢复执行。

## 2. 演练设计与步骤

### 2.1 步骤 1：批量保存笔记并产生 Outbox 任务

模拟用户连续快速保存 20 篇笔记：

```bash
for i in $(seq 1 20); do
  curl -X POST http://localhost:8080/api/notes \
    -H "Authorization: Bearer <TOKEN>" \
    -H "Content-Type: application/json" \
    -d "{\"title\":\"分布式系统笔记 $i\",\"contentMarkdown\":\"一致性与可用性权衡 $i\"}"
done
```

**验证点**：
- 业务事务内部同批写入 `note` 表与 `async_task` 表（`NOTE_SEARCH_SYNC` 与 `AI_PIPELINE` 类型）。
- 同一笔记的多次更新会被 `AsyncTaskEnqueuer` 合并为单个 PENDING 任务，避免无限堆积。

### 2.2 步骤 2：模拟服务在任务处理中途崩溃 (Crash Simulation)

在后台 Worker 正在消费 `async_task` 时，强制终止 JVM 进程：

```bash
kill -9 <PID>
```

此时数据库中部分任务处于 `RUNNING` 状态，持有 `lease_token` 与 `leased_until`。

### 2.3 步骤 3：应用重启与租约超时自愈

重新启动应用：

```bash
java -jar target/lightbox-0.0.1-SNAPSHOT.jar
```

**观察与断言**：
1. `leased_until` 过期后，`AsyncTaskWorker` 在下一次轮询拉取到超时的 `RUNNING` 任务。
2. 指标 `lightbox_async_task_lease_recovered_total` 递增。
3. 重新获取新的租约后任务被重新执行并最终进入 `SUCCEEDED` 状态。
4. 检查 Elasticsearch 索引与 AI 摘要，确认所有 20 篇笔记的索引均同步完成，数据无遗漏。

## 3. 指标观测项

- `lightbox.async.task.enqueued`: 任务入队计数器（按 taskType 分组）。
- `lightbox.async.task.succeeded`: 任务成功计数器。
- `lightbox.async.task.lease_recovered`: 租约过期自动恢复任务计数器。

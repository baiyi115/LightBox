# 场景 05：Demo 沙箱隔离与定时清理验证

## 1. 目标

验证 Demo 演示沙箱环境在用户交互时的独立数据隔离性，以及到期沙箱在多实例环境下的幂等认领与级联资源清理能力。

## 2. 演练设计与步骤

### 2.1 步骤 1：创建 Demo 体验会话

```bash
curl -X POST http://localhost:8080/api/public/demo/sessions
```

返回 `demoSessionId` 与临时沙箱 Token。

**验证点**：
- 数据克隆完成后，所有对笔记的增删改查均带有沙箱隔离属性。
- 沙箱环境下的变更不触发全局搜索索引与真实 AI 配额扣减。

### 2.2 步骤 2：模拟会话过期与定时清理

1. 数据库中手动或自然等待 `expires_at` 到期。
2. `DemoSessionCleanupScheduler` 周期触发 `cleanupExpired()`。
3. 通过 `demoSessionMapper.claimForCleanup(sessionId)` 进行原子条件更新（认领成功后状态转为 `CLEANING`）。

**验证点**：
- 多个 Worker 实例同时执行清理时，只有一个实例能认领成功并执行物理删除与 MinIO 资源回收。
- 不会出现重复清理或并发删除脏数据的情况。
- 耗时由 `lightbox.demo.session.cleanup.time` 记录。

## 3. 指标观测项

- `lightbox.demo.session.cleanup.time`: 沙箱资源清理执行耗时 Timer。
- `lightbox.demo.session.active`: 当前活跃沙箱数 Gauge。

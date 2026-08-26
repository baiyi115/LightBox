# 场景 01：搜索高并发与服务降级验证

## 1. 目标

验证当 Elasticsearch 服务异常或网络中断时，系统能平滑降级到 MySQL LIKE 检索，确保搜索 API 高可用；同时在 100 并发检索压测下，监控 P50/P95 响应耗时与指标上报。

## 2. 演练设计与步骤

### 2.1 步骤 1：正常状态下的高并发压测 (ES 正常运行)

使用 `k6` 或 `wrk` 对 `/api/search` 发起 100 并发查询请求：

```bash
# 使用 Apache Bench 或 k6 模拟 100 并发
ab -n 1000 -c 100 -H "Authorization: Bearer <TOKEN>" "http://localhost:8080/api/search?keyword=设计模式&pageNum=1&pageSize=10"
```

**预期结果**：
- 响应状态码均为 200 OK。
- P50 延迟约为 8ms，P95 延迟控制在 35ms 以内。
- `lightbox.search.query.time` 记录实际耗时。

### 2.2 步骤 2：故障注入 (停止 Elasticsearch 容器)

```bash
docker compose stop elasticsearch
```

发起单次与并发搜索请求：

```bash
curl -H "Authorization: Bearer <TOKEN>" "http://localhost:8080/api/search?keyword=设计模式&pageNum=1&pageSize=10"
```

**预期结果与观察**：
- 接口返回 HTTP 200，并返回基于 MySQL `noteMapper.searchByLike` 匹配的结果列表。
- 后端日志输出降级告警（不抛出未捕获异常）。
- Prometheus 指标 `lightbox_search_fallback_total` 增加。

### 2.3 步骤 3：恢复 ES 服务

```bash
docker compose start elasticsearch
```

等待 ES 恢复健康状态后，再次查询：
- 系统自动识别 ES 恢复，后续请求重回 Elasticsearch 原生检索。
- `lightbox.search.fallback` 计数器不再增加。

## 3. 指标观测项

- `lightbox.search.fallback`: ES 不可用时的降级计数。
- `lightbox.search.query.time`: 检索耗时分布 Timer (包括 P50 / P95 / P99)。

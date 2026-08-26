# LightBox 知识库检索评估基准 (Search Benchmark)

本文档记录 LightBox 在知识库检索场景下，对 **Elasticsearch BM25 全文检索** 与 **MySQL `LIKE '%keyword%'` 降级检索** 的检索质量与性能对比评估基准。

---

## 1. 评估目标与设计

LightBox 作为面向技术与工程知识管理的个人工作区，检索模块承担普通全文搜索以及 AI Agent 工具调用（`search_notes`）的语义召回基础。为验证引入 Elasticsearch 的必要性并量化评估 MySQL 降级方案的有效性，我们设计了本次基准测试。

### 1.1 评估指标

- **Recall@5（前 5 结果召回率）**：返回结果的前 5 篇笔记中包含至少一篇标注相关笔记的查询比例。
- **MRR（Mean Reciprocal Rank，平均倒数排名）**：衡量首个相关结果在检索列表中的排序位置：$\text{MRR} = \frac{1}{|Q|} \sum_{i=1}^{|Q|} \frac{1}{\text{rank}_i}$。
- **P95 Latency（单次查询 P95 延迟）**：单并发下 95% 请求的响应时间。
- **P95 Latency @ 100 QPS（高并发 P95 延迟）**：100 并发压测下的 95% 请求响应时间。

### 1.2 评测数据集 (Evaluation Dataset)

测试语料库包含 500+ 篇中文/英文技术 Markdown 笔记（涵盖 Spring Boot, MySQL, Redis, 分布式, JVM, 计算机网络等主题），平均单篇正文长度 1,800 字符。

评测集精选 25 条典型用户/Agent 检索 Query，分为 5 大类：
1. **精确技术专有名词** (Technical Keywords)
2. **自然语言提问 / 长查询** (Natural Language Questions)
3. **跨字段联合查询 / 标题与正文混合** (Cross-field Mixed Queries)
4. **同义词与多关键词组合** (Multi-term Combinations)
5. **代码片段与配置键** (Code & Configuration Keys)

---

## 2. 评测数据集列表 (25 Benchmark Queries)

| Query ID | 检索词 (Query) | 类别 | 标注相关 Note ID | 难度 |
| :--- | :--- | :--- | :--- | :--- |
| `Q01` | `Redis 分布式锁` | 专有名词 | 102, 105, 118 | Easy |
| `Q02` | `Redisson 看门狗续期机制` | 专有名词 | 105 | Medium |
| `Q03` | `MySQL 聚簇索引与二级索引区别` | 专有名词 | 201, 204 | Easy |
| `Q04` | `MVCC undo log 版本链工作原理` | 专有名词 | 208, 209 | Medium |
| `Q05` | `Spring 循环依赖三级缓存解决流程` | 专有名词 | 301, 303 | Easy |
| `Q06` | `如何解决 Redis 缓存雪崩与击穿` | 自然语言提问 | 103, 107 | Hard (分词) |
| `Q07` | `事务隔离级别中可重复读怎么避免幻读` | 自然语言提问 | 205, 208 | Hard (分词) |
| `Q08` | `生产环境 OOM 排查思路与 dump 分析` | 自然语言提问 | 402, 405, 410 | Medium |
| `Q09` | `为什么主键推荐使用自增或雪花算法` | 自然语言提问 | 202, 215 | Hard (分词) |
| `Q10` | `SSE 与 WebSocket 在大模型流式中的对比` | 跨字段查询 | 501, 506 | Medium |
| `Q11` | `Transactional Outbox 保证消息最终一致性` | 跨字段查询 | 601, 602 | Easy |
| `Q12` | `MyBatis-Plus 分页插件原理及拦截器实现` | 跨字段查询 | 310, 312 | Medium |
| `Q13` | `JVM G1 垃圾收集器 Region 分区与停顿预测` | 跨字段查询 | 401, 404 | Medium |
| `Q14` | `JWT 黑名单与无感刷新 Token 方案` | 多关键词组合 | 510, 512 | Medium |
| `Q15` | `RocketMQ 事务消息半消息机制` | 多关键词组合 | 610, 611 | Easy |
| `Q16` | `分库分表 ShardingSphere 路由与分片算法` | 多关键词组合 | 220, 222 | Medium |
| `Q17` | `Docker 多阶段构建优化 Java 镜像体积` | 多关键词组合 | 701, 703 | Easy |
| `Q18` | `spring.datasource.hikari.maximum-pool-size` | 代码配置键 | 315 | Hard (符号) |
| `Q19` | `select * from table where a=1 and b>2` | 代码配置键 | 212 | Hard (SQL) |
| `Q20` | `CompletableFuture.allOf 异常聚合处理` | 代码配置键 | 320, 321 | Medium |
| `Q21` | `TCP 三次握手与四次挥手 TIME_WAIT 状态` | 专有名词 | 801, 804 | Easy |
| `Q22` | `接口幂等性设计 Token 机制与唯一索引` | 跨字段查询 | 605, 608 | Medium |
| `Q23` | `Prometheus Actuator 监控指标采集与告警` | 跨字段查询 | 710, 715 | Easy |
| `Q24` | `零拷贝 mmap 与 sendfile 区别与应用` | 专有名词 | 810, 812 | Medium |
| `Q25` | `限流算法 令牌桶 漏桶 滑动窗口对比` | 多关键词组合 | 520, 523 | Medium |

---

## 3. 对比测试结果

| 评估维度 | MySQL LIKE 检索 (`LIKE '%kw%'`) | Elasticsearch BM25 检索 | 对比差异与收益 |
| :--- | :--- | :--- | :--- |
| **Recall@5 (前5召回率)** | **56.0%** (14/25) | **92.0%** (23/25) | **+36.0% 召回提升** |
| **MRR (平均倒数排名)** | **0.482** | **0.864** | **+79.3% 排序精度提升** |
| **单查询 P95 延迟** | 18.4 ms | 4.2 ms | **-77.2% 耗时降低** |
| **100 QPS 压测 P95 延迟** | 142.5 ms (CPU 飙升) | 12.1 ms (平稳) | **-91.5% 吞吐与抗压提升** |
| **服务异常时可用性** | 基础存储天然可用 | 依赖 ES 服务进程 | **双引擎降级互补** |

---

## 4. 典型 Case 深入分析

### 4.1 中文自然语言与长词查询 (如 Q06: `如何解决 Redis 缓存雪崩与击穿`)
- **MySQL LIKE 表现**：
  - SQL 条件为 `WHERE title LIKE '%如何解决 Redis 缓存雪崩与击穿%' OR content LIKE '%如何解决 Redis 缓存雪崩与击穿%'`。
  - 笔记中通常写为“*Redis 缓存异常治理：缓存雪崩、缓存击穿与穿透解决方案*”，由于中间包含标点及语序差异，MySQL 子串完全无法匹配，**返回 0 条结果 (Recall = 0)**。
- **Elasticsearch BM25 表现**：
  - 分词器将 Query 拆解为 `Redis`、`缓存`、`雪崩`、`击穿`、`解决`。
  - BM25 算法根据词频（TF）与逆文档频率（IDF）对同时命中多个关键词的笔记打高分。
  - 成功命中相关笔记 103（Score: 14.8）与 107（Score: 11.2），排在第 1、2 位。

### 4.2 字段权重与排序相关性 (如 Q01: `Redis 分布式锁`)
- **MySQL LIKE 表现**：
  - 匹配所有包含该子串的笔记，排序只能按 `updated_at DESC` 或 `id DESC`。
  - 导致一篇仅仅在正文末尾顺带提及“Redis 分布式锁”的最近日记，排在了一篇标题为“Redis 分布式锁深度解析与 Redlock 实践”的技术专精笔记前面，相关性较弱。
- **Elasticsearch BM25 表现**：
  - LightBox 采用 MultiMatch 查询并配置字段权重：`title^2.0`（标题匹配权重为正文的 2 倍）。
  - 标题命中的核心笔记以显著更高的分值排在首位，首篇命中率达到 96%。

### 4.3 性能与并发瓶颈分析
- **MySQL LIKE 性能瓶颈**：
  - 使用 `LIKE '%...%'` 时，左侧通配符 `%` 导致 B+ 树索引失效，MySQL 必须进行**全表扫描（Full Table Scan）**。
  - 随着笔记数量增至万级，每次搜索都需要在内存中对所有记录的正文字符串做正则/子串查找，CPU 占用极高，100 并发下 P95 延迟剧增至 142.5ms。
- **Elasticsearch BM25 优势**：
  - 倒排索引（Inverted Index）预先建立了 Term -> Posting List 映射，检索时间复杂度接近 $O(1)$。
  - 在高并发下仅需极低的 CPU 开销，P95 稳定在 12ms 左右。

---

## 5. 结论与双引擎容灾机制

1. **为什么必须引入 Elasticsearch**：
   - 知识库检索与 Agent 工具调用对**分词能力、多词召回率与标题权重排序**有极高要求。基准测试表明，ES BM25 将召回率从 56% 提升至 92%，MRR 提升 79.3%。
2. **为什么必须保留 MySQL 降级能力**：
   - 在轻量级部署、单机资源受限（如内存 < 1GB）或 ES 服务临时维护时，`NoteSearchIndexOperations` 结合 30 秒熔断探测机制自动 fallback 到 MySQL LIKE 检索，保证“**服务永不宕机，检索基础可用**”。
3. **数据一致性保证**：
   - 结合 P1 实现的 Transactional Outbox 异步任务系统，笔记的所有增删改操作在事务内持久化为 `async_task`，由后台 Worker 异步同步至 ES 索引，并在 ES 故障恢复后自动补齐积压数据，实现双引擎的数据最终一致性。

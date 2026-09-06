# LightBox 系统深度优化实施计划

> **状态（2026-09-06）**：本文档已由 [2026-09-06-system-audit.md](./2026-09-06-system-audit.md) 取代。
> P1.1/P1.3/P2.3/P3.1/P3.2 已全部落地（含本计划未覆盖的后续修复）；P1.2（用户缓存）与 P2.1（ES 熔断）未实施——前者仍为待办，后者因 Elasticsearch 已在 `0e05bb4`/`d0b9464` 中彻底移除而作废。

- **日期**：2026-09-05
- **定位**：在现有高可靠架构基线之上，针对“并发写冲突、认证查库瓶颈、IP 伪造安全、ES 容灾熔断、集群并发锁及前端构建性能”进行专项加固。
- **原则**：保持架构克制，不引入冗余的外部重型组件（如 Kafka 等），遵循高内聚、易测试、可度量的生产级改造标准。

---

## 一、 现状评估与核心问题（Gap Analysis）

| 模块 | 当前现状 | 潜在隐患 / 性能瓶颈 |
| :--- | :--- | :--- |
| **笔记保存 (Note)** | `NoteService.updateNote` 仅做变更比较与 `updateById`，无并发版本控制 | 多端/多标签编辑或前端高频自动保存与手动提交乱序时，导致**写丢失（Lost Update）** |
| **鉴权认证 (Security)** | `JwtAuthenticationFilter` 每次请求都通过 `UserMapper.selectOne` 查库 | 每条 API 请求额外增加一次 MySQL 查询，高 QPS 下直接成为 DB 连接池瓶颈 |
| **安全限流 (RateLimit)** | `ClientIpUtils.resolve` 盲信 `X-Forwarded-For` 头部第一项 | 客户端可任意构造伪造头部，彻底绕过接口防刷与登录防爆破机制 |
| **搜索检索 (Search)** | 依赖 `try-catch` 捕获 ES 异常后回退 MySQL | 当 ES 发生网络延迟、GC 暂停或高负载时，请求线程被长耗时挂起，引发 Tomcat 线程耗尽雪崩 |
| **Agent 并发互斥** | 使用 `ConcurrentHashMap<Long, AtomicBoolean>` 本地锁 | 在多实例或容器集群化部署时失效，同一会话可能被并发执行导致状态错乱 |
| **前端与交互** | `vditor` 及大型依赖打包在主 chunk 中；未处理 409 冲突提示 | 首屏体积偏大；并发保存冲突时缺少可视化对比与保留合并交互 |

---

## 二、 阶段划分与里程碑

```
┌────────────────────────────────────────────────────────┐
│ P1: 核心数据安全与性能基线 (Day 1 - Day 3)            │
│  ├─ 笔记更新乐观并发控制 (Optimistic Locking)          │
│  ├─ JWT 用户详情多级缓存 (Caffeine / Redis)            │
│  └─ 可信代理 IP 解析与防伪造加固                       │
└───────────────────────────┬────────────────────────────┘
                            │
┌───────────────────────────▼────────────────────────────┐
│ P2: 弹性容灾与分布式治理 (Day 4 - Day 6)              │
│  ├─ Elasticsearch 故障熔断断路器 (Circuit Breaker)     │
│  ├─ Agent 会话并发互斥升级为 Redis 分布式租约锁        │
│  └─ SSE 异常脱敏与客户端断开级联取消下游任务           │
└───────────────────────────┬────────────────────────────┘
                            │
┌───────────────────────────▼────────────────────────────┐
│ P3: 前端性能与协同体验进阶 (Day 7 - Day 8)            │
│  ├─ Vite 构建代码分包 (Code Splitting) 与懒加载        │
│  └─ 409 保存冲突对比弹窗与本地合并机制                 │
└────────────────────────────────────────────────────────┘
```

---

## 三、 详细实施方案

### P1：核心数据安全与性能基线（最高优先级）

#### 1.1 笔记更新乐观并发控制（Optimistic Locking）
- **目标**：杜绝多标签页或乱序网络请求导致的覆盖写丢失。
- **数据库迁移**：
  - 新增 Flyway 脚本 `V4__note_optimistic_lock.sql`：
    ```sql
    ALTER TABLE `note` ADD COLUMN `version` BIGINT NOT NULL DEFAULT 0 AFTER `pinned`;
    ```
- **后端改造**：
  - 在 `NoteEntity.java` 中增加 `@Version private Long version;`。
  - `UpdateNoteRequest` 增加可选字段 `Long expectedVersion`；若前端传递了 `expectedVersion`，更新时以其作为 CAS 条件。
  - 当发生 `OptimisticLockerException` 或更新行数为 0 时，抛出统一业务异常 `ResultCode.NOTE_CONFLICT`（HTTP 409 Conflict），并在响应中附带当前最新快照的 `version` 和 `updatedAt`。
- **验收标准**：
  - 编写并发更新单元测试：两线程持有同一初始版本并行提交修改，后提交者必须命中 409 异常。

#### 1.2 JWT 认证用户信息多级缓存
- **目标**：消除每请求访问 MySQL 的性能开销，显著提升接口吞吐量。
- **改造方案**：
  - 引入本地高性能缓存（Caffeine）或 Redis 缓存，针对 `username -> LoginUser` 进行快速读取，TTL 设定为 5~10 分钟。
  - 在用户关键状态变更时（密码修改、账号停用、沙箱销毁），主动淘汰该用户的缓存 Key。
- **代码变动点**：
  - `LightBoxUserDetailsService.java`：使用 `@Cacheable(value = "user_details", key = "#username")` 或注入 Caffeine Cache 实例。
  - `UserService.java` / `AuthService.java`：在状态变更处补充 `@CacheEvict`。
- **验收标准**：
  - 运行基准压测，鉴权接口 QPS 提升 300% 以上，MySQL 上的用户表 QPS 趋近于 0。

#### 1.3 可信代理 IP 解析加固
- **目标**：封堵通过自定义 `X-Forwarded-For` 绕过限流防刷的安全漏洞。
- **改造方案**：
  - 在 `application.yml` 新增配置 `security.trusted-proxies`（例如 `127.0.0.1,10.0.0.0/8,172.16.0.0/12`）。
  - 重构 `ClientIpUtils.resolve(HttpServletRequest request)`：
    - 检查 `request.getRemoteAddr()` 是否位于受信任代理列表内。
    - 若不在受信任列表中，**直接返回 `getRemoteAddr()`**，忽略任何外部客户端伪造的 `X-Forwarded-For`。
    - 若位于受信任列表内，则从右向左依序解析反向代理追加的真实链路 IP。
- **验收标准**：
  - 补充针对伪造 Header、单代理、多级代理场景的测试用例。

---

### P2：弹性容灾与分布式治理

#### 2.1 Elasticsearch 故障熔断断路器（Circuit Breaker）
- **目标**：防止 ES 慢查询或无响应时耗尽后端容器线程池。
- **设计规范**：
  - 实现基于滑动窗口（Sliding Window）的无锁轻量级断路器，或集成 Resilience4j。
  - 状态流转：
    - **CLOSED**：正常请求走 ES；统计近 20 次请求的超时/错误率。
    - **OPEN**：连续失败 5 次或错误率超过 50% 时触发熔断，持续 30 秒。在此期间所有搜索请求**零等待直接短路降级到 MySQL 关键词全文检索**。
    - **HALF-OPEN**：熔断冷却后放行 3 次探活请求；若成功则恢复 CLOSED，若失败则重新 OPEN。
  - 导出 Micrometer 指标：`search_circuit_breaker_state`。
- **验收标准**：
  - 模拟 ES 端口关闭或引入人工 10 秒超时延时，验证断路器立即切换并在 < 5ms 内全量降级到 MySQL。

#### 2.2 Agent 会话并发互斥升级为 Redis 分布式租约锁
- **目标**：集群部署下防止同一会话被并发触发。
- **改造方案**：
  - 替换 `AgentService` 中的 `ConcurrentHashMap<Long, AtomicBoolean>`。
  - 使用 Redis 原子指令：`SET lock:agent:conversation:{id} {runId} NX EX 120`。
  - 会话执行结束或抛出异常时通过 Lua 脚本安全释放锁（验证 `runId` 匹配才 `DEL`）。
  - 若正在运行，快速返回“当前会话正在思考中，请稍候”错误，或排队等待。
- **验收标准**：
  - 模拟多线程/多实例同时对同一会话发送 Prompt，严格只允许一个执行器进入并生成内容。

#### 2.3 SSE 异常脱敏与客户端断开级联取消
- **目标**：保护敏感异常信息不泄漏，并在前端关闭/断开时节约下游 LLM 费用与算力。
- **改造方案**：
  - 包装 `SseEmitter` 监听 `onTimeout` 和 `onError`，当监听到客户端主动断开连接（Broken pipe 或 RST）时，触发下游异步任务的 `Thread.interrupt()` 或 `CompletableFuture.cancel(true)`，终止 HTTP 与 LLM 链路。
  - 全局捕获 SSE 流程中的非业务受检异常，向前端流式下发脱敏后的错误事件 `{"event":"error","data":"系统繁忙，请稍后重试"}`，避免直接向客户端输出含内部堆栈或配置明文的信息。

---

### P3：前端性能与协同体验进阶

#### 3.1 前端 Vite 构建优化与 Code Splitting
- **目标**：减小首屏 JS Bundle 大小，提升首屏加载速度（FCP / LCP）。
- **实施要点**：
  - 修改 `frontend/vite.config.ts`：
    ```ts
    build: {
      rollupOptions: {
        output: {
          manualChunks: {
            'vendor-vue': ['vue', 'vue-router', 'pinia'],
            'vendor-element': ['element-plus', '@element-plus/icons-vue'],
            'vendor-editor': ['vditor']
          }
        }
      },
      chunkSizeWarningLimit: 1200
    }
    ```
  - 路由视图采用动态导入：`() => import('../views/WorkspaceView.vue')`。
- **验收标准**：
  - 构建产物中不再出现超 1.5MB 的单一巨型 `index.js`，主包体积下降 40% 以上。

#### 3.2 笔记并发冲突对比与保留机制（前端）
- **目标**：当后端返回 `409 Conflict` 时，提供平滑且不丢失用户输入的恢复体验。
- **交互设计**：
  - 前端捕获 HTTP 409 状态码，自动阻止当前更新覆盖；
  - 弹出“内容已被更新”对话框，展示两列对比：**当前云端版本** vs **本地待保存修改**；
  - 提供快捷操作选项：
    1. “覆盖云端”（带最新版本号强刷覆盖）；
    2. “放弃本地”（重新加载云端最新内容）；
    3. “另存为新笔记”（将本地草稿作为独立副本保存）。

---

## 四、 风险评估与回滚方案

| 风险项 | 应对预防措施 | 回滚机制 |
| :--- | :--- | :--- |
| **乐观锁引起前端频繁保存失败** | 前端需确保更新成功后自动回填后端返回的新 `version`；保留本地临时草稿 | 数据库字段保留默认值 0；代码中若 `expectedVersion == null` 则跳过 CAS 校验保持旧逻辑兼容 |
| **用户信息缓存不一致** | 设置较短的基础 TTL（10 分钟），并在密码/权限变更的关键链路增加强一致性的 Cache Evict | 配置项支持 `security.cache.enabled=false` 一键关闭缓存直查 DB |
| **ES 熔断器误触发** | 熔断阈值设立最小请求样本（例如 20 次）以防偶发网络抖动导致误熔断 | 降级目标为 MySQL 关键词检索，功能完全可用，仅排序分词精度微降 |

---

## 五、 验证与压测计划

1. **功能回归测试**：
   - 运行全部 50+ 个现有测试用例，保证零回归：`mvn test`。
   - 针对新增组件（乐观锁、断路器、分布式租约、IP 工具）编写独立的单元测试用例。
2. **并发与冲突演练**：
   - 使用多线程模拟 10 个并发保存请求操作同一笔记，验证版本递增与 409 拦截准确率。
3. **故障注入演练**：
   - 关闭 Elasticsearch 容器实例，验证断路器在指定超时内平滑降级至 MySQL 且日志无死锁。
   - 伪造 `X-Forwarded-For: 1.1.1.1`，验证未配可信代理时不会被采纳为客户端真实 IP。

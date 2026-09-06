# LightBox 全量功能与逻辑审计报告

> **修复进展（2026-09-06，第二轮）**：M1（改密后按 iat 吊销旧 token，`UserTokenRevocationRegistry`）、M4（注册 5 次/小时限流 + 统一枚举文案）、M19（HikariCP 显式配置）、M10（V7 ngram FULLTEXT 索引 + 搜索/AI 召回 FULLTEXT 优先、LIKE 兜底 + 关键词转义）、M9（purgeNote 事务提交后清理孤儿图片，先核对他处引用）。
> 低级别项一并修复：3 处 `@Transactional` 补 `rollbackFor`、分享过期时间必须为将来、登录失败计数 INCR+PEXPIRE 原子化、tag 重名竞态返回 409、TreeBuilder 成环节点告警、前端已登录访问 /login 重定向工作台。
> **回归**：后端 267 个测试全绿；前端 vue-tsc + build 通过。
>
> **M17 缩小版（Testcontainers 冒烟，`MySqlMigrationSmokeTest`）**：真实 MySQL 容器（mysql:8.0.39，与 compose 同版本）加载 `sql/lightbox.sql` 基线 → Flyway 应用 V2~V7，验证迁移链完整、ngram FULLTEXT 中文检索命中、乐观锁 CAS 拒绝过期更新。无 Docker 环境自动跳过（`disabledWithoutDocker`）。
>
> **⚠️ 冒烟测试当场抓到并修复的部署级缺陷**：`sql/lightbox.sql` 混入了 V2~V7 的结构内容（user/operation_log 扩展列、note.version、FULLTEXT、async_task/agent_*/ai_config 表），任何**全新环境**（compose initdb → Flyway baseline 1 → 重放 V2~V7）都会在 V2 处以 "Duplicate column" 失败——即此前未提交的 version 列改动和 M18 最初的"补齐"方案都会导致首次部署挂掉。最终修复：快照还原为**纯 V1 基线**（仅含 V2 之前的 10 张表），文件头部注明"禁止在此添加 post-V1 变更"；M18 的正确结论是"该文件仅是 V1 基线而非完整快照，缺 V2+ 表属预期"。
>
> **第一轮（同日）**：H1、H2、H3、H5、H6、H8、H9、H10、H11、M6、M7、M8、M13、M14、H4（delta 不落库 + 清理任务）、H7（DEMO token 吊销即时生效）、M11、M12、M20、M23 及文档同步。
>
> **仍未实施（接受现状或需架构决策）**：M5（api_key 加密存储）、M21（token 迁移 HttpOnly Cookie）、M22（分享页 sanitize 显式配置）、M15/M16（多实例租约续期与恢复，单实例部署无碍）。

- **日期**：2026-09-06
- **范围**：后端全部模块（安全认证 / 业务服务 / Agent 与异步任务 / 基础设施配置）+ 前端（Vue 3 + Vite）+ 数据库迁移 + Docker/脚本 + 测试与文档
- **方法**：静态代码审计，所有问题均附 `文件:行号` 证据；关键结论（乐观锁 500 问题）已人工复核
- **关联文档**：[2026-09-05-system-optimization-plan.md](./2026-09-05-system-optimization-plan.md)（文末附完成状态对照）

---

## 一、执行摘要

项目整体质量较高：所有权校验（OwnershipGuard）全覆盖、事务边界清晰、缓存与异步任务表设计成熟、Docker 生产化到位、依赖无已知 CVE。但存在 **1 个本次乐观锁改动引入的正确性缺陷**、**1 个前后端断层**（后端 409 已实现而前端完全未接入）、以及 **一批安全加固项未落地**（XFF 伪造、actuator/ Swagger 暴露、Demo token 吊销即时性）。

**必须优先处理的 Top 5：**

1. 并发编辑触发 revision 唯一键冲突 → 500 而非 409（本次未提交改动引入）
2. 前端不传 `expectedVersion` 且无 409 冲突处理 UI —— 乐观锁功能前后端断层
3. X-Forwarded-For 可伪造 → 登录防爆破、限流、审计日志全部可绕过
4. Agent SSE 每个 token 增量同步落库 + 全库无清理任务 → 写放大与表无限增长
5. 客户端断开不取消下游 LLM 调用 + chatStream 失败静默重发导致答案重复

---

## 二、高严重度（H）

### H1. 并发编辑时 revision 唯一键冲突把 409 变成 500（本次改动引入，已人工复核）

- 位置：`NoteService.java:120`（快照插入在 `updateById` 之前）→ `NoteRevisionService.java:80-89`（`nextVersionNo = latest + 1` + insert）+ `sql/lightbox.sql:76`（`uk_note_revision_note_version` 唯一键）。
- 链路：两个并发事务都通过 `expectedVersion` 预检查 → 都基于同一条 latest revision 算出相同 `versionNo` → 第二个 insert 阻塞在唯一键上，第一个提交后第二个抛 `DuplicateKeyException`。该异常发生在 `NoteService.java:135` 乐观锁检查**之前**，`GlobalExceptionHandler.java:53-57` 兜底返回 500，用户看到的是服务器错误而非可恢复的冲突。
- 修复：先 `updateById`（乐观锁通过）再写快照；或捕获 `DuplicateKeyException` 转 409。

### H2. 乐观锁功能前后端断层：前端不传 `expectedVersion`，无任何 409 处理 UI

- 后端 `UpdateNoteRequest.expectedVersion` 已实现，但前端 `UpdateNotePayload = CreateNotePayload`（`frontend/src/types/api.ts:313-323`）不含该字段，`NoteDetail`（api.ts:218-231）也没有 `version` 字段 —— 第一层预检查永远不会命中，只剩 `@Version` 兜底。
- 409 发生时：`http.ts:125-127` 拦截器直接 `ElMessage.error` 弹英文报错；`NoteEditor.vue:1809-1811` 的 `catch {}` 吞掉异常，仅置 `saveStatus='error'`；`DocumentToolbar.vue:150-152` 的重试按钮原样重发旧 payload，远端已变则再次 409 死循环。**无对比弹窗、无"覆盖/放弃/合并"选项、不自动重拉远端**（即优化计划 P3.2 完全未实现）。
- 附带缺陷：`stores/workspace.ts:310-326` `renameNote` 先 `getNoteDetail` 再全量 PUT（title+content+folder+tags），重命名会把旧 content 覆盖到他人新内容上（lost update）。

### H3. X-Forwarded-For 可伪造，防爆破/限流/审计全部可绕过（P1.3 未实现）

- `ClientIpUtils.java:10-16`、`LoginAttemptLimiter.java:80-95` 直接取 XFF 第一段；`RateLimitAspect.java:91-115` 有格式校验但无条件信任第一跳。
- 影响：登录失败计数 key = `md5(username:ip)`，每次换伪造 XFF 即无限重试；`@RateLimit` 公共接口（setup/demo/上传）同理可绕过；`OperationLogAspect.java:64` 审计 IP 不可信。`application-prod.yaml:2` 的 `forward-headers-strategy: framework` 对这些直接读 header 的代码无效。
- 修复：新增 `security.trusted-proxies` CIDR 配置，仅当 `remoteAddr` 可信时才从右向左解析 XFF；三处实现合并为单一工具类。

### H4. Agent SSE 每个 token 增量同步落库 + 运行数据无限增长

- `AgentService.java:95-101,134` 的 `recordingConsumer` 对包括 `answerDelta` 在内的所有事件调用 `AgentRunService.recordEvent()` → 每个 chunk 一次同步 INSERT，位于 LLM 流式读取关键路径（还在 `aiTaskExecutor` 线程内串行执行）。
- 全库无 `agent_run` / `agent_run_event` / `agent_message` 清理任务（`@Scheduled` 仅 AsyncTask、PendingAction、Demo 三处）。
- 修复：delta 事件不落库（仅保留工具调用/状态迁移等关键事件），或落库前聚合；增加按时间保留的清理任务。

### H5. SSE 断开不取消 LLM 调用；chatStream 失败静默重发导致答案重复

- `AgentController.java:110-111` `onTimeout/onError` 仅 complete/记日志，不向执行链传取消标志；`/api/agent/operate` 的非流式调用期间完全无法感知断开（P2.3 未实现）。
- `OpenAiCompatibleClient.java:219-228`：流式失败后 catch 后调 `chatWithTools` 重发完整请求 —— 若流已吐出部分内容，前端答案文本重复、双倍 token 计费、原始异常被吞。
- 修复：传入取消 token（`AtomicBoolean`）在 chunk 回调检查；fallback 仅在"尚未吐出任何内容"时执行。

### H6. `aiTaskExecutor` 线程池：max 永不生效 + CallerRuns 阻塞 Tomcat 线程

- `AiConfig.java:41-55`：core=4 / max=8 / queue=32 —— JDK 语义下队列不满不会扩容，实际并发恒为 4；队列满时 `CallerRunsPolicy` 让 Tomcat 请求线程同步执行整个 Agent 轮次（最长 5 轮 × 120s 读超时），SSE emitter 都来不及返回。
- 修复：调小 queue 或用 SynchronousQueue 让 max 生效；拒绝时返回 429 类业务码。

### H7. Demo 会话吊销后 DEMO token 在普通端点仍有效

- `JwtAuthenticationFilter.java:42-48` 只校验用户状态与 `expires_at`，不查 `demo_session.status`；吊销（`DemoSessionLifecycleService.java:66-81`）只改表状态，session 状态检查只在 `@RequireDemoCapability` 端点生效（`DemoAccessPolicy.java:56-73`）。
- 后果：管理员 `revoke-all` 并删除工作区数据后，持有 token 者仍可访问 `/api/users/me` 等非注解端点，直到 token 自身过期。修复：filter 对 DEMO token 校验 session 状态，或吊销时同步禁用 demo 用户。

### H8. 生产环境 Swagger / OpenAPI 完全公开

- `SecurityConfig.java:43` 无条件 permitAll，`OpenApiConfig.java` 无 profile 区分，prod 未关 springdoc。修复：prod profile 关闭 `springdoc.api-docs.enabled` 或 `@Profile("!prod")`。

### H9. 脚本硬编码 MinIO 弱口令并已提交仓库

- `scripts/start-minio.ps1:9-10`：access key = secret key = `241105241105`（纯数字、同用户名），与 `.env.example` 的强口令约定冲突，易被复用到生产。修复：缺失时报错退出而非回退默认值。

### H10. Actuator 端点仅要求登录、无角色隔离

- `application.yaml:46-53` 暴露 `metrics,prometheus,info`；`SecurityConfig.java:44,47` 下任何 USER / Demo 会话 JWT 可读 `/actuator/prometheus`（含业务与 JVM 指标）。修复：`requestMatchers("/actuator/**").hasRole("ADMIN")`。

### H11. 编辑器链接插入不校验协议，可注入 `javascript:` URL（存储型 XSS 通道）

- `NoteEditor.vue:1200-1226` `confirmLinkEditor` 只检查非空，`javascript:alert(1)`、`data:` 均可写入 markdown，公开分享页点击即执行。修复：白名单 http/https/mailto。

---

## 三、中严重度（M）

### 安全与认证

| # | 问题 | 证据 |
|---|---|---|
| M1 | 修改密码不吊销既有 token；无 refresh token；access TTL 12h + 黑名单 fail-open，泄漏窗口大 | `UserService.java:37-46`、`application.yaml:90`、`TokenBlacklist.java:45-55` |
| M2 | 注册接口无 `@RateLimit`，且用户名/邮箱分别报错可枚举 | `AuthController.java:31-35`、`AuthService.java:56-66` |
| M3 | TokenBlacklist / 限流 / 防爆破在 Redis 故障时全部 fail-open（同机部署下同时失效） | `TokenBlacklist.java:45-55`、`RateLimitAspect.java:66-68`、`LoginAttemptLimiter.java:43-60` |
| M4 | JWT 每请求查库，用户详情无缓存（P1.2 未实现；好处是权限变更即时生效） | `JwtAuthenticationFilter.java:42`、`LightBoxUserDetailsService.java:20-28` |
| M5 | `ai_config.api_key` 明文入库（读取掩码做得好，存储未加密） | `sql/lightbox.sql:252`、`AiConfigEntity.java:25-26` |

### 业务逻辑（乐观锁相关优先）

| # | 问题 | 证据 |
|---|---|---|
| M6 | 409 响应不带最新 `version`/`updatedAt`（计划要求，前端对比弹窗也依赖它） | `BusinessException` 无 data 字段、`GlobalExceptionHandler.java:24-26` |
| M7 | `restoreRevision` / `deleteNote` / `pinNote` 不检查乐观锁更新行数，冲突静默"成功" | `NoteRevisionService.java:138`、`NoteService.java:164,304` |
| M8 | `expectedVersion=null` 的兼容路径并发下仍 409（老客户端无重试逻辑）；Agent `approveUpdateNote` 不带版本且用缓存的 folderId/tagIds 回写，pending 期间的变更会被覆盖 | `NoteService.java:135-143`、`AgentToolExecutor.java:169-179` |
| M9 | 删除/清空笔记不清理引用的 MinIO 图片，无孤儿文件 GC，存储只增不减 | `NoteService.java:158-204` |
| M10 | 搜索 `%LIKE%` 双前导通配符全扫（`content_plain` 为 LONGTEXT 无 FULLTEXT），`countByLike` 再扫一遍；AI 召回按多关键词逐个全扫放大 | `NoteMapper.java:14-32`、`NoteKeywordSearcher.java:55`、`NoteAiAnswerService.java:181-190,218` |
| M11 | `NoteQueryRequest.pageSize` 无 `@Max`，可拉全量并写入 Redis 缓存 30 分钟 | `NoteQueryRequest.java:12-13` |
| M12 | `hasNotesInFolder` 未过滤 `deleted_at IS NULL`，回收站笔记永久阻止文件夹删除 | `FolderService.java:118-125` |
| M13 | SSE 超时 120s < Agent 最坏执行时间（120s × 5 轮），且无心跳事件，长工具调用期间 emitter 被腰斩 | `AgentController.java:87`、`AgentService.java:27` |
| M14 | Agent 错误事件直接下发 `ex.getMessage()`，可能泄漏下游端点/HTTP 状态 | `AgentService.java:202` |
| M15 | AsyncTask 租约 30s 无心跳续租，任务超 30s 后多实例会双执行 AI pipeline | `AsyncTaskWorker.java:74-77`、`AsyncTaskProperties.java:15` |
| M16 | `recoverInterruptedRuns` 启动时全表清锁，多实例滚动发布会误杀其他节点的运行中会话 | `AgentRunService.java:180-189`、`AgentConversationMapper.java:18-19` |
| M17 | 测试全部为单元/Mockito，零 `@SpringBootTest`：迁移脚本从未在真实 MySQL 验证、SecurityConfig 授权矩阵无测试、Mapper SQL 无验证、乐观锁无并发集成测试 | `src/test` 全目录 |

### 基础设施与前端

| # | 问题 | 证据 |
|---|---|---|
| M18 | `sql/lightbox.sql` 缺 V2 的 4 张表（site_config/demo_*）与 user/operation_log 扩展列，与实体漂移 | `sql/lightbox.sql` vs `V2__admin_and_demo_foundation.sql` |
| M19 | HikariCP 零调优（默认池 10 与 MySQL max-connections=30、AI 线程池共享，无 leak-detection） | `application.yaml:16-20`、`docker-compose.yml:55` |
| M20 | `GlobalExceptionHandler` 的 `ConstraintViolationException` 直接回传 `ex.getMessage()`（泄漏方法名/参数路径）；缺 `MaxUploadSizeExceededException`（>5MB 落 500 而非 413） | `GlobalExceptionHandler.java:38-41` |
| M21 | token 存 localStorage（XSS 可窃取，无 v-html 直接渲染用户内容部分缓解）；登出只清当前 scope，demo/template 残留 token 不清 | `frontend/src/api/http.ts:6,28-30,56-64`、`stores/auth.ts:30-39` |
| M22 | 公开分享页 vditor 预览未显式配置 sanitize，完全依赖 Lute 默认行为 | `PublicShareView.vue:31-34`、`NoteEditor.vue:211-247` |
| M23 | 前端构建产物入库：`vite.config.js`、`vite.config.d.ts`、`*.tsbuildinfo` 被 git 跟踪，易漂移 | `frontend/`（`git ls-files` 确认） |

---

## 四、低严重度（L，摘要）

- **后端**：`trimOldRevisions` 全量加载修订（应 selectCount）；`replaceNoteTags` 循环单条 insert；`checkTagNameUnique` check-then-insert 竞态（冲突表现为 500 而非 409）；share 接受过去时间的 `expiresAt`；`restoreNote` 用 UpdateWrapper 绕过乐观锁；3 处 `@Transactional` 缺 `rollbackFor`；`searchByLike` 用 `SELECT *` 拖 `content_md` 大字段；OwnershipGuard 三处重复实现（缺 deleted_at 过滤参数）；关键词未转义 `%`/`_`；`LoginAttemptLimiter` increment/expire 非原子（失败可永久锁定）；TreeBuilder 成环节点被静默丢弃（无 warn 日志）；索引冗余（`idx_note_folder`/`idx_note_parent` 被复合索引左前缀覆盖）；根目录 `META-INF/` 生成物入库；`elasticsearch/` 空目录残留；日志无文件 appender/结构化格式；`spring.profiles.default: local` 但无对应配置文件；`parseToolCalls` 吞异常把原始 JSON 当答案展示；Agent 配额在参数校验前扣减、聊天路径无 AiRateLimiter；`AsyncTaskEnqueuer` 去重竞态（无唯一约束）；SSE data 多行分帧不完整；`runSequences` 在 WAITING_APPROVAL 期间不清理；`createAndAcquireRun` 的 FAILED 审计记录随事务回滚（死代码）；graceful shutdown 10s < Agent 最坏时长。
- **前端**：路由守卫死代码（已登录访问 /login 不重定向）；503 消息硬编码为搜索语境；`beforeunload` 只存草稿不 flush 保存；草稿恢复弹窗可被并发确认覆盖；`manualChunks` 的 `id.includes('vue')` 宽匹配；`.env.development` 硬编码后端地址绕过 vite proxy。

---

## 五、已确认实现良好的点

1. **所有权/越权**：OwnershipGuard（id+userId 联查）覆盖 note/folder/tag/revision/share/agent 全部资源；Agent 工具一律以当前登录用户身份执行；公开分享校验 token+enabled+过期+软删。
2. **事务与缓存**：写路径单事务覆盖快照/标签/异步任务入队；缓存失效全部经 `AfterCommitExecutor` 提交后执行；事务内无远程 IO；`AiSummaryService` 条件更新不 bump version（正确配合乐观锁）。
3. **修订机制**：20 条上限 + 300s 编辑会话合并 + 内容去重 + 恢复前强制备份 + 环/悬空父防护。
4. **异步任务表**：lease token + 指数退避 + max_attempts + 死信 + 条件更新防脏写 + 指标齐全。
5. **Agent 安全闭环**：pending action Redis GET+DEL 原子 claim、按 userId 隔离、写操作先确认；SSE 异步线程正确传递 SecurityContext；断线 `Last-Event-ID` 续传。
6. **图片上传**：类型白名单 + 扩展名匹配 + 魔数签名 + 大小限制 + 文件名清洗 + 服务端 UUID 命名 + 公开路径前缀强制 + 上传限流，无路径穿越面。
7. **配置与部署**：敏感配置全部 `${VAR}` 必填外部化、JWT secret ≥32B 校验、Docker 多阶段构建 + 非 root + healthcheck + 内部端口不对外、Flyway baseline 模式自洽、依赖全部较新无 CVE。
8. **前端**：Vite 分包（vendor-editor/element/vue/http）与全路由懒加载已完成（P3.1 ✅）；搜索高亮 v-html 先 escape 只放行 `<em>`；无 console 泄漏；编辑器销毁清理完整；SSE 处理 401。

---

## 六、与 2026-09-05 优化计划的状态对照

| 计划项 | 状态 | 说明 |
|---|---|---|
| P1.1 笔记乐观锁 | **基本完成（未提交）** | 主体正确，但遗留 H1（唯一键 500）、M6（409 无版本载荷）、M7（三处不检查行数）、M8（Agent 路径未适配） |
| P1.2 JWT 用户缓存 | ❌ 未实现 | 每请求仍查库 |
| P1.3 可信代理解析 | ❌ 未实现 | 即 H3 |
| P2.1 ES 熔断器 | ➖ 已过时 | ES 已在 b5d4ac7/0e05bb4 彻底移除，计划文档与 ROADMAP.md:41 未同步 |
| P2.2 Agent 分布式锁 | 🟡 部分达成 | 已用 DB 原子锁 `acquireActiveRun` + 崩溃恢复，单实例安全；多实例遗留 M16（全表清锁）与 M15（租约续租） |
| P2.3 SSE 取消与脱敏 | ❌ 未实现 | 即 H5 + M14 |
| P3.1 Vite 分包/懒加载 | ✅ 已完成 | — |
| P3.2 409 冲突对比 UI | ❌ 未实现 | 即 H2，且需先补 M6 的 409 版本载荷 |

---

## 七、建议修复顺序

**第一批（本次改动收口 + 最高危安全，1~2 天）**
1. H1：调整 updateNote 顺序（先乐观锁更新后写快照）或捕获 DuplicateKeyException → 409；补并发集成测试
2. H3：可信代理解析 + 三处 IP 工具合并（计划 P1.3 原方案）
3. H8/H9/H10：prod 关 swagger、删脚本弱口令、actuator 限 ADMIN（半小时级改动）
4. H11：链接协议白名单

**第二批（乐观锁前后端闭环，2~3 天）**
5. M6：BusinessException 增加数据载荷，409 回传最新 version/updatedAt
6. H2：前端传 `expectedVersion`、409 对比弹窗（覆盖/放弃/另存）、renameNote 改为只提交 title
7. M7/M8：三处补行数检查；Agent approveUpdateNote 改读 DB + 字段级合并

**第三批（Agent/异步稳定性，2~3 天）**
8. H4：delta 不落库 + 运行数据清理任务；H5：断开取消 + fallback 条件化；H6：线程池参数
9. H7：DEMO token 吊销即时性；M13/M14：SSE 心跳 + 错误脱敏；M15/M16：多实例租约与恢复

**第四批（体验与健壮性）**
10. M9 孤儿图片 GC、M10 FULLTEXT 索引、M11 pageSize 上限、M12 回收站阻塞删文件夹、M17 集成测试补齐、M18 补齐 lightbox.sql、M20 异常处理补洞、M23 清理入库的构建产物、文档与 ES 措辞同步

# LightBox 运维与功能验收

本文档面向可部署、可验收的个人知识工作区。默认单实例部署，MySQL 是业务与任务的权威状态，Redis 中的向量和缓存可以重建。不要将编译通过或 Mock 测试通过解释成完成了生产环境验收。

## 升级与图片卷迁移

Flyway 是 schema 的唯一来源：新装环境从 V1 baseline 开始建表，再依次执行 V2—V18；已有环境保持 `baseline-on-migrate`（`baseline-version: 1`），从当前版本继续执行未应用的迁移（V10 JWT 吊销、V11 摘要元数据、V12 资源清单和演示清理租约，V13—V17 页面树、页面链接、图标与封面，V18 演示预热池的基线列）。升级前备份数据库及图片；不要修改已经执行过的旧迁移，也不要把 `sql` 初始化脚本重新挂进 MySQL 的 initdb 目录。

Compose 现在使用 `uploads_data:/app/uploads` 命名卷，镜像中的 `/app/uploads` 由 `lightbox` 用户拥有。旧版 `./uploads` 不会自动复制到新卷。在 Linux 部署目录、保留原 `.env` 的前提下，先构建新镜像，然后停应用并迁移到空卷：

```bash
docker compose build lightbox
docker compose stop lightbox
docker compose run --rm --no-deps -T --user root --entrypoint sh   -v "$PWD/uploads:/legacy:ro" lightbox -c   'test -z "$(find /app/uploads -type f -print -quit)" && cp -a /legacy/. /app/uploads/ && chown -R lightbox:lightbox /app/uploads'
docker compose up -d lightbox
```

核对历史图片仍可读取后再处理旧目录。目标卷非空时，上述命令拒绝复制，请先核对已有数据。`docker compose down -v` 会删除数据库/图片卷，不用于常规升级。

使用 MinIO 时设置 `.env.example` 中的四个 `LIGHTBOX_STORAGE_MINIO_*` 变量；Compose 已透传。这里的备份脚本仅支持本地图片，MinIO 桶需由对象存储自身的备份方式保护。

## 代理与身份

生产关闭 Spring 的全局转发头重写，由 `ClientIpResolver` 按真实连接地址判断是否信任 `X-Forwarded-For`。`LIGHTBOX_TRUSTED_PROXIES` 只填真实入口代理的 IP/CIDR。Docker 中宿主机 nginx 到容器的连接地址可能是 bridge 网关，需根据部署实际地址配置，不能仅因为请求头自称可信就放行。

注销和改密吊销记录存于 `auth_revocation`；Redis 只是尽力写入的镜像。数据库不可读时无法确认吊销状态，请求失败。吊销记录按过期时间定期清理。JWT 仍存于浏览器 localStorage，图片仍为持链接公开读取；本轮修复的是删除所有者边界，没有引入私有文件授权下载。

## 归档与迁移

账户菜单可导出 `lightbox-workspace.zip`，导入 `.md` 或 ZIP。服务端端点：

| 方法 | 路径 | 行为 |
|---|---|---|
| GET | `/api/workspace/archive` | 导出当前用户有效笔记、目录、标签及本人引用图片 |
| POST multipart `file` | `/api/workspace/archive` | 追加导入到当前身份，不覆盖原工作区 |

LightBox ZIP 包含 `manifest.json`、`notes/*.md` 和 `assets/*`。导入会重新生成目录/笔记/图片映射，复用当前用户同名标签，并重映射 Markdown/HTML 中形如 `/notes/123` 的内部链接。归档中的旧 ID 仅作映射键，不能指定目标用户、复用分享 token 或写入任意服务器路径。备份中不包含密码、JWT、模型密钥；数据库级备份则包含系统配置，应妥善保管。

普通 Markdown ZIP 支持文本与目录；单个 Markdown 的标题取文件名。普通 ZIP 中的相对图片、外部站点图片和任意 Markdown 方言链接不自动迁移；返回并显示提示。图片往返请使用 LightBox 的工作区 ZIP。

限制：每类笔记/目录/标签/图片最多 500 项；上传及解压总量最多 32MiB；ZIP 文件条目最多 1001、含目录总条目最多 1501；禁止绝对路径、盘符、反斜杠、上级跳转、重名文件和循环父级。导出 Markdown 会同时存在于文本文件和清单中，因此服务端使用更保守的导出内容体积限制。回收站、历史版本、分享设置与 Agent 会话不属于便携归档，完整灾备使用数据库/图片配套备份。

## 摘要、任务与索引

笔记属性展示摘要、生成时间、与当前正文是否一致，以及最近 30 条任务。保存后的版本变化会重新读取状态；活动任务每 5 秒刷新。可以重新生成或重试失败任务：

| 方法 | 路径 | 权限/结果 |
|---|---|---|
| GET | `/api/notes/{id}/tasks` | 本人笔记最近 30 项 |
| POST | `/api/notes/{id}/ai/regenerate` | 当前身份、能力/AI 配置/配额检查，3 次/分钟 |
| POST | `/api/notes/{id}/tasks/{taskId}/retry` | 本人有效笔记的 `AI_PIPELINE`/`VECTOR_INDEX`，仅 DEAD/RETRY_WAIT，5 次/分钟 |
| GET | `/api/admin/ai/index` | ADMIN，模型签名、有效笔记数、前 200 篇有效性抽样与当前模型重建任务统计 |
| POST | `/api/admin/ai/index/rebuild?afterId=0` | ADMIN，按 ID 游标每页入队 200 篇，30 次/分钟 |

持久任务由 MySQL Outbox 统一控制重试，不叠加旧 Redis Runner 的重试/成功标记。PENDING → RUNNING → SUCCEEDED，失败进入 RETRY_WAIT/DEAD；内容过时、笔记被删或能力关闭的确定性跳过记录为 SKIPPED，不冒充生成成功。模型空摘要或执行异常会触发失败。演示会话不生成后台 AI 管线，管理端重建也排除会话用户。

向量以「用户、笔记、Embedding endpoint+model 签名」保存完整快照；先计算全部向量，再用 Redis Lua 版本比较原子发布。失败保留旧快照。查询复核数据库所有者、删除状态和正文指纹，RRF 各路按笔记去重。签名不包含密钥，不能识别提供商在同名模型背后静默更换模型的情况。

首次启用、切换模型、Redis 清空或从备份恢复后，在管理端点击重建。提交数代表入队数，不代表已经生成；随后刷新状态。界面抽样不是全部已索引数量，任务统计也不含普通 AI_PIPELINE 内的索引子步骤。快照有效期 7 天，过期需重新生成；历史模型快照随 TTL 回收。用户索引集合和应用内遍历余弦计算仍适用于个人小规模数据，本轮没有宣称向量数据库级别的规模或延迟。

旧 `AIPipelineService.afterNoteSaved` 和 Redis 死信读取接口只保留兼容/历史诊断；生产保存路径使用 Outbox，当前失败以笔记任务接口为准。

## 演示资源与审批

演示发布复制引用图片到独立 `releases/{generation}`，访客克隆/重置复制到独立 `workspaces/{generation}`。复制前用独立事务记录 STAGING 清单；业务提交才激活。复制后事务失败留下的 STAGING，24 小时后通过 RESOURCE_CLEANUP 回收。

演示预热池（V18）：`demo_session` 增加 `baseline_json`、`default_note_id`、`prepared_at`。后台单线程 worker 先把发布模板克隆成 READY 工作区，访客进入时只做一次 `SELECT ... FOR UPDATE SKIP LOCKED` 认领，不再在请求里同步克隆整个模板。克隆和还原同一时刻只跑一个：服务器 1 vCPU、容器 512 MB，17 MB 的发布快照解析成对象树后占用不小，并发两份会把 MySQL 和 swap 一起压满。

worker 是优先级队列，回收排在补货之前；补货一次只加一个工作区，加完重新排队，这样访客离开后的还原最多等一个正在跑的克隆，而不是等一整轮补货。访客离开后先按基线还原差异，再换新的 session id 放回池中；旧 JWT 指向的行已经删除，继续用旧 token 访问返回 401。还原后核对有效页数，与基线不符就丢弃该工作区重新克隆，不会把半还原的数据交给下一位访客。池里超出目标数量的 READY 工作区由定时任务裁掉，不再长期占用一份完整副本。

还原只处理差异：按 `baseline_json` 记录的页面 id 比对标题、正文、父级、排序、置顶、图标、封面、摘要和删除状态，只写回有差异的页面。访客新建的页面删除；被彻底删除的页面用原 id 重建，所以 `/notes/{id}` 链接和反向链接不会失效；出链只为被改写的页面重算。标签、分享（token 重新生成）和 Agent 会话整体重建，`prepared_at` 之后的版本记录删除。

池大小由 `LIGHTBOX_DEMO_POOL_SIZE`（默认 2）控制，`LIGHTBOX_DEMO_POOL_ENABLED=false` 回退到同步克隆。Compose 只会透传显式列出的变量，这三个池参数现在已在 `docker-compose.yml` 中列出（`ENABLED` / `SIZE` / `IDLE_MINUTES`），写进 `.env` 才会生效。1 vCPU 的部署建议用 `SIZE=1`：每多一份常驻副本就多一次完整克隆，而单核 worker 克隆时会和请求线程抢 CPU。池中没有 READY 工作区时创建接口返回 503，`/api/public/demo/status` 的 `warmingUp` 置为 true，前端据此轮询；管理端 `GET /api/admin/demo/pool` 查看数量，`POST /api/admin/demo/pool/warm` 手动补池。

2026-11-07 实测（1 vCPU / 957 MB VPS，2,021 页模板，发布快照 17.1 MB，宿主机 swap 已被其他常驻服务占用）：

| 操作 | 实测 |
|---|---|
| 预热克隆一个工作区 | 190～250 秒 |
| 池空闲时进入演示（认领） | 1.00 秒 |
| 池正在克隆时进入演示 | 3.19～4.38 秒 |
| 回收还原 | 约 23～43 秒（含读取 17 MB 发布快照），只写回有差异的页面 |

验收脚本造了 4 处差异（改 1 页、移入回收站 1 页、彻底删除 1 页、新建 1 页），回收后正好写回 4 页，其余页面只读取比对、没有写回；被彻底删除的页面按原 id 重建，访客新建的页面和标签消失，关闭后的旧 token 返回 401。只浏览、没有编辑的会话回收时日志为 `touchedPages=0`。

重置和关闭会锁定会话行，旧图片清单与数据库删除同事务提交，提交后才由任务逐对象删除；存储失败继续重试，不执行整用户前缀删除。清理只删除本人、非发布、未被其他笔记/历史引用的对象。CLEANING 有 5 分钟租约，异常后可重新领取。历史发布保留供回滚，因此不自动回收 ARCHIVED 发布图片；长期大量发布需另行制定保留策略。普通未引用上传图片尚无全局垃圾扫描。

Agent 更新提议必须先执行 `get_note_content`，保存实际读取版本及原正文。批准时校验版本，冲突返回 409；数据库笔记写入、动作结果与最终动作状态同事务。重复批准返回原结果。多动作需全部解决才结束 Run，定时扫描处理过期动作及并发批准后的状态收敛。内容差异是文本变更块展示，多处编辑合并为一个块，未实现逐字符语义比较。

## 数据库与图片备份恢复

以下脚本用于 Linux/Bash + 当前 Compose 配置。备份需要短暂维护窗口，停止应用后一起保存数据库和图片，并生成校验和：

```bash
bash scripts/backup/backup.sh
# 或指定一个尚不存在的目录
bash scripts/backup/backup.sh backups/before-upgrade
```

产物：`database.sql`、`uploads.tar.gz`、`manifest.txt`、`SHA256SUMS`。脚本用严格权限创建目录，拒绝覆盖已有备份；退出时尝试重新启动应用。数据库备份包含账号密码哈希和 AI 配置，不能公开上传。脚本不自动备份 `.env`，需自行保管部署密钥。

恢复仅接受独立、空的本地存储安装（无账号/笔记、无图片文件）。先准备同版本代码、镜像和 `.env`，运行：

```bash
bash scripts/backup/restore.sh /absolute/path/to/backup --empty-target
```

脚本核对校验和、存储类型和目标空状态，恢复数据库和图片后修正卷权限并启动应用。任一步失败时保持应用停止，核对错误后处理，避免将部分恢复状态当作完成。Redis 不在备份内，搜索缓存/配额计数会重新开始；向量需重建，JWT 吊销记录已经包含在 MySQL 中。不要在承载现有数据的环境尝试恢复，也不要为通过空状态检查而清空现有环境。

一次恢复演练应在独立机器/空环境执行：登录 → 检查目录/标签 → 打开带图片笔记与历史 → 验证分享有效期 → 查看待审批动作 → 重建向量 → 对照备份前笔记和图片计数。记录备份大小、耗时、恢复耗时及检查结果。本轮只完成脚本语法校验，没有在本机执行 Docker 备份/恢复演练。

## JVM 内存预算与重启窗口

线上出现过一次整站中断：`-XX:MaxMetaspaceSize=96m` 在首次使用 AI/Agent 接口后触发 `OutOfMemoryError: Metaspace`，`-XX:+ExitOnOutOfMemoryError` 让进程直接退出，容器重启；重启窗口内笔记详情与 AI 对话全部失败。处理方式不是继续上调一个数字，而是按实测重新分配预算，并让预算在耗尽前可见。

实测（1 vCPU / 957 MB 的 VPS，prod profile）：

| 时点 | 已加载类 | Metaspace |
|---|---|---|
| 启动完成 | 17,439 | 82.7 MB |
| 首次 AI 对话后 | 18,545 | 88.4 MB |
| 多轮对话后（稳态） | 约 18,700 | 约 90 MB |

之后继续对话只增加几十个类：这是「功能命中后才加载」的增长，不是泄漏，所以 metaspace 不能用启动后的数字估算。

预算（`docker-compose.yml`、`Dockerfile`、`.env.example` 中的默认 `JAVA_OPTS`）：

| 区域 | 上限 | 依据 |
|---|---|---|
| 堆 | 160 MB | 实测约 60 MB |
| Metaspace | 192 MB | 实测约 90 MB，保留约 2 倍余量 |
| Code cache | 48 MB | |
| Direct memory | 24 MB | |

合计 424 MB，容器 `mem_limit: 512m` 留出线程栈和 JVM 自身开销。改动其中任何一项都要同时核对 `mem_limit`：容器上限低于 JVM 各上限之和时，进程会在写 metaspace 时被 cgroup 杀掉（SIGKILL，没有 Java 日志），比 OOM 更难排查。

MySQL 侧有同样的问题，只是触发者是演示克隆：2026-11-08 一次池内补货时，mysqld 的 anon 内存达到 249 MB，被 256 MB 的 cgroup 上限杀掉，容器重启期间的每次查询都返回 500，前端表现为「笔记详情加载失败」、侧栏空白。现在 `mem_limit` 为 320m，`--innodb-buffer-pool-size=96M` 不变。上限只是封顶，空闲时并不占用；不要为了给别的服务腾内存把它压回 256m。

启动时间：1 vCPU 上只开 C1（`-XX:TieredStopAtLevel=1`）实测冷启动约 50 秒（宿主机负载高时接近 60 秒），默认 C2 为 74 秒，崩溃重启的不可用窗口就是这个时长，所以默认保留 C1；CPU 富余、更看重峰值吞吐的部署再移除。

观测：

- 启动日志打出 `JVM metaspace budget: ...`；上限低于 128 MB 时直接记 WARN（96 MB 就属于这一档）。
- 每 5 分钟检查一次占用，越过 85% 记 WARN、95% 记 ERROR，只在等级上升时记录，不会刷屏。
- Prometheus 指标 `lightbox_jvm_metaspace_usage`（0–1，无上限时为 -1），可与下面的检索/Agent 指标一起告警：

```promql
lightbox_jvm_metaspace_usage > 0.85
```

- 手工核对：`/actuator/metrics/jvm.memory.used?tag=area:nonheap&tag=id:Metaspace`。
- 告警触发时同时上调 `-XX:MaxMetaspaceSize` 和 `mem_limit`，只改一个会把问题从 OOM 变成 SIGKILL。

重启窗口内，Caddy 站点配置了 `handle_errors`：上游连不上（502/503/504）时返回中文维护页并带 `Retry-After: 20`，浏览器看到的是「正在重启」而不是默认错误页或白屏；接口请求同样收到 503，由前端按原有的「服务暂时不可用」处理。该配置位于服务器 `/etc/caddy/Caddyfile`。

2026-11-05 至 2026-11-12 期间，页面响应还额外带 `Clear-Site-Data: "cache"`：修复前被缓存了一年的 403 资源不会因普通刷新而重新请求，这个头让浏览器在下一次页面加载时主动丢弃本站缓存，旧条目被替换为正常的 200。资源与 `/api/*` 响应不带该头。到期后从服务器 Caddyfile 删除 `@document` matcher 和对应的 `header` 两行即可。

## 指标与评测

`/actuator/prometheus` 保持现有安全策略。下面的 PromQL 针对本轮新增 histogram：

```promql
histogram_quantile(0.95, sum by (le) (rate(lightbox_search_query_time_seconds_bucket[5m])))
histogram_quantile(0.95, sum by (le) (rate(lightbox_agent_first_token_seconds_bucket[5m])))
histogram_quantile(0.95, sum by (le) (rate(lightbox_agent_run_duration_seconds_bucket[5m])))
sum(rate(lightbox_async_task_failed_total[5m]))
```

首 Token 从 Run 启动到首次 `answer_delta`/非流式 `answer`；总生成时长到等待审批或生成结束，排除用户等待审批的时间。工具思考事件不计作回答首 Token。只在条件更新成功后记终态计数，重试/终态竞争不重复计成功。进程崩溃时内存计时不能补全，重启恢复不会伪造观测值。

检索质量与性能的评测入口沿用 `src/test/java/com/natsu/lightbox/it/RagQualityEvalIT.java` 及仓库已有评测夹具。先记录模型、endpoint、笔记规模和索引完成状态，再比较关键词/混合召回的指标；使用真实模型跑完并保存结果后，才将 P95、召回率等数值写进简历。本轮没有生成真实模型质量或负载性能结论。

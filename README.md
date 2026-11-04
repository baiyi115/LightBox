<p align="center">
  <img src="docs/logo.svg" width="72" alt="LightBox" />
</p>

<h1 align="center">LightBox</h1>

<p align="center">个人知识工作区：Markdown 笔记、MySQL 关键词检索、持久异步任务与可审批 AI Agent。</p>

## 功能

- **知识管理**：Markdown 笔记编辑、真实保存状态、本地草稿恢复、历史版本快照回滚、单页 Markdown 导出
- **迁移与摘要**：Markdown/工作区 ZIP 导入导出，页面、标签、本人图片往返；摘要新鲜度、任务状态及失败重试
- **结构组织**：无限层级嵌套页面（图标 / 封面）、标签分类、回收站、公开分享链接
- **双链与大纲**：`[[标题]]` 页面链接自动生成反向链接，右侧大纲可跳转标题
- **关键词检索**：MySQL ngram FULLTEXT，结果附带命中片段、页面路径与更新时间
- **可靠异步任务**：Transactional Outbox 模式，基于数据库事务持久化任务，支持分布式租约、指数退避重试与死信兜底
- **持久化 AI Agent**：基于有限状态机（FSM）的 Agent 运行体系，单调递增事件序列号（seq），支持 SSE 流式传输与断线续传，受控写操作强制审批
- **可观测性**：集成 Prometheus 自定义业务指标与 Actuator 端点（任务积压、P95 延迟、搜索耗时、缓存命中率）
- **存储与安全**：图片按内容哈希分片落本地磁盘（可切换 MinIO）、JWT 鉴权与黑名单、IP 速率限制、演示沙箱会话隔离与自动清理

## 架构

```
Browser (Vue 3 SPA)
    │  REST API + SSE (持久事件按 seq 补发)
    ▼
Spring Boot 3（静态资源 + /api）
    ├── MySQL 8           业务主数据、Outbox、Agent 事件/审批、JWT 吊销与资源清单
    ├── Redis 7           热点缓存、向量快照、并发防重、滑动窗口限流
    ├── 本地磁盘 / MinIO  笔记图片存储（默认本地磁盘，SHA-256 分片）
    ├── OpenAI 兼容 API    Chat Completions、Agent 决策、意图识别与主题提取
    └── Prometheus        系统运行时与业务关键链路可观测性度量
```

- **部署**：多阶段 Docker 构建将前端产物打包集成至后端 JAR，单镜像对外提供 SPA 与 REST/SSE API；`docker-compose.yml` 完整编排 App、MySQL、Redis、RocketMQ。
- **异步可靠性**：笔记创建/内容更新触发的 AI 管线任务在业务事务内同步写入 `async_task` Outbox 表，后台 Worker 以带租约机制安全拉取、批量执行，应用崩溃或重启后可重新领取未完成任务；执行可能重试，外部副作用仍需幂等保护。
- **Agent 状态机**：Agent 执行全生命周期建模（`CREATED` → `RUNNING` → `WAITING_APPROVAL` → `SUCCEEDED`/`FAILED`），持久事件按序编号，前端断线可按 `afterSeq` 补发；`answer_delta` 仅实时传输，重连后读取最终消息。审批绑定模型实际读取的笔记版本，重复批准返回已提交的结果。
- **搜索与 AI 引用召回**：MySQL ngram FULLTEXT + Redis 向量快照 + 改写召回，通过按笔记去重的 RRF 融合，为 AI 问答提供本人有效笔记引用。向量使用应用内余弦计算，适用于个人小规模工作区。
- **可观测性**：暴露 `/actuator/prometheus` 端点，采集异步任务积压量、Agent 运行耗时与首 Token 延迟、搜索耗时、缓存命中率等度量。

## 技术栈

**前端** · Vue 3 · TypeScript · Vite · Element Plus · Vditor

**后端** · Java 17 · Spring Boot 3 · MyBatis-Plus · MySQL 8 · Redis 7 · 本地文件存储（可选 MinIO） · Micrometer Prometheus

## 快速部署

```bash
cp .env.example .env   # 填入密码、JWT、AI 配置
docker compose up -d --build
```

## 本地开发

依赖：JDK 17、Node 22、Docker（可选）

```bash
cp .env.example .env
docker compose up -d mysql redis

# 后端
./mvnw spring-boot:run

# 前端
cd frontend && npm ci && npm run dev
```

> 注意：compose 里的 mysql/redis 默认不向宿主机发布端口，上述「本机跑后端」的流程需要自行补 `ports:` 映射；直接 `docker compose up -d --build` 跑整套栈则无需改动。

## 测试

```bash
./mvnw verify                   # 单元/HTTP + MySQL 冒烟 + 可选 MQ/RAG 集成验证
cd frontend && npm run lint && npm run format:check && npm run build
```

集成冒烟测试（`MySqlMigrationSmokeTest`）会启动真实 MySQL/Redis 容器，验证 Flyway V1—V17、ngram FULLTEXT、乐观锁、审批事务/幂等、Outbox 条件更新和资源清单事务；本机没有 Docker 时自动跳过。

前端使用 ESLint（flat config）与 Prettier，`npm run format` 可本地修复格式；后端用 Spotless（palantir-java-format）在 `verify` 阶段校验，`./mvnw spotless:apply` 一次修复整棵源码树。

## 已知限制与部署注意

- 部署在反向代理（nginx 等）之后时，必须把代理地址配置到 `LIGHTBOX_TRUSTED_PROXIES`，否则客户端 IP 按代理地址计算，影响限流与登录防爆破。
- 默认部署使用 MySQL 8；关键词搜索依赖 ngram FULLTEXT。向量快照有效期 7 天，Redis 清空或模型变化后需在管理端重建。
- AI 服务 API Key 存储于数据库 `ai_config` 表（管理端展示时掩码）；如不接受明文落库，可通过环境变量配置。
- 访问令牌（JWT）由前端保存在 localStorage，有效期 12 小时；改密后旧令牌自动失效。
- JWT 吊销以 MySQL 为准，Redis 清空不会恢复已注销的令牌；数据库不可用时无法确认吊销状态，请求失败。
- 图片仍为持链接可读；资源所有者检查约束删除权限，工作区 ZIP 只打包本人图片。
- 多实例水平扩展未完整验证（异步任务租约无心跳续租、Agent 恢复按单实例设计），请以单实例部署。
- Swagger/OpenAPI 仅在非生产环境开放。

## 运维

- [归档、备份恢复、索引重建与指标说明](docs/operations.md)

默认图片挂载已改为 `uploads_data` 命名卷。旧版本使用 `./uploads` 的部署必须先迁移图片，再启动新应用；操作步骤见运维说明。不要通过 `docker compose down -v` 升级已有数据的部署。

## License

本项目基于 [MIT License](./LICENSE) 开源。

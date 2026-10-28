<p align="center">
  <img src="docs/logo.svg" width="72" alt="LightBox" />
</p>

<h1 align="center">LightBox</h1>

<p align="center">个人知识工作区：Markdown 笔记、MySQL 关键词检索、高可靠异步任务与可恢复 AI Agent。</p>

## 功能

- **知识管理**：Markdown 笔记编辑、真实保存状态、本地草稿恢复、历史版本快照回滚
- **结构组织**：树形目录 / 文件夹 / 标签分类 / 回收站 / 分享链接
- **关键词检索**：MySQL 关键词匹配，支持按置顶和时间排序分页
- **可靠异步任务**：Transactional Outbox 模式，基于数据库事务持久化任务，支持分布式租约、指数退避重试与死信兜底
- **持久化 AI Agent**：基于有限状态机（FSM）的 Agent 运行体系，单调递增事件序列号（seq），支持 SSE 流式传输与断线续传，受控写操作强制审批
- **生产级可观测性**：集成 Prometheus 自定义业务指标与 Actuator 端点（任务积压、P95 延迟、搜索耗时、缓存命中率）
- **存储与安全**：图片按内容哈希分片落本地磁盘（可切换 MinIO）、JWT 鉴权与黑名单、IP 速率限制、演示沙箱会话隔离与自动清理

## 架构

```
Browser (Vue 3 SPA)
    │  REST API + SSE (带断线恢复 seq)
    ▼
Spring Boot 3（静态资源 + /api）
    ├── MySQL 8           业务主数据、Transactional Outbox (async_task)、Agent 状态机与事件日志
    ├── Redis 7           热点缓存、并发防重、滑动窗口限流、JWT 黑名单
    ├── 本地磁盘 / MinIO  笔记图片存储（默认本地磁盘，SHA-256 分片）
    ├── OpenAI 兼容 API    Chat Completions、Agent 决策、意图识别与主题提取
    └── Prometheus        系统运行时与业务关键链路可观测性度量
```

- **部署**：多阶段 Docker 构建将前端产物打包集成至后端 JAR，单镜像对外提供 SPA 与 REST/SSE API；`docker-compose.yml` 完整编排 App、MySQL、Redis、RocketMQ。
- **异步可靠性**：笔记创建/内容更新触发的 AI 管线任务在业务事务内同步写入 `async_task` Outbox 表，后台 Worker 以带租约机制安全拉取、批量执行，应用崩溃或重启后可重新领取未完成任务；执行可能重试，外部副作用仍需幂等保护。
- **Agent 状态机**：Agent 执行全生命周期建模（`CREATED` → `RUNNING` → `WAITING_APPROVAL` → `SUCCEEDED`/`FAILED`），事件单调递增编号存储，前端断线可按 `afterSeq` 补发缺失事件。
- **搜索与 AI 引用召回**：基于 MySQL 的关键词检索，为 AI 问答提供用户可见范围内的引用材料。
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
./mvnw test                     # 后端全量测试（单元 + Testcontainers 集成冒烟）
cd frontend && npm run build    # 前端类型检查与构建
```

集成冒烟测试（`MySqlMigrationSmokeTest`）会启动真实 MySQL/Redis 容器，验证 Flyway 迁移链、ngram FULLTEXT 中文检索与乐观锁并发行为；本机没有 Docker 时自动跳过。

## 已知限制与部署注意

- 部署在反向代理（nginx 等）之后时，必须把代理地址配置到 `LIGHTBOX_TRUSTED_PROXIES`，否则客户端 IP 按代理地址计算，影响限流与登录防爆破。
- 关键词搜索依赖 MySQL ngram FULLTEXT 索引，要求 MySQL 5.7.3+。
- AI 服务 API Key 存储于数据库 `ai_config` 表（管理端展示时掩码）；如不接受明文落库，可通过环境变量配置。
- 访问令牌（JWT）由前端保存在 localStorage，有效期 12 小时；改密后旧令牌自动失效。
- 多实例水平扩展未完整验证（异步任务租约无心跳续租、Agent 恢复按单实例设计），请以单实例部署。
- Swagger/OpenAPI 仅在非生产环境开放。

## License

本项目基于 [MIT License](./LICENSE) 开源。

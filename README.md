<p align="center">
  <img src="docs/logo.svg" width="72" alt="LightBox" />
</p>

<h1 align="center">LightBox</h1>

<p align="center">个人知识工作区：Markdown 笔记、混合检索、高可靠异步任务与可恢复 AI Agent。</p>

## 功能

- **知识管理**：Markdown 笔记编辑、真实保存状态、本地草稿恢复、历史版本快照回滚
- **结构组织**：树形目录 / 文件夹 / 标签分类 / 回收站 / 分享链接
- **混合检索**：Elasticsearch BM25 检索 + MySQL LIKE 自动降级 + 异步文档索引同步
- **可靠异步任务**：Transactional Outbox 模式，基于数据库事务持久化任务，支持分布式租约、指数退避重试与死信兜底
- **持久化 AI Agent**：基于有限状态机（FSM）的 Agent 运行体系，单调递增事件序列号（seq），支持 SSE 流式传输与断线续传，受控写操作强制审批
- **生产级可观测性**：集成 Prometheus 自定义业务指标与 Actuator 端点（任务积压、P95 延迟、搜索降级率、缓存命中率）
- **存储与安全**：MinIO 媒体对象存储、JWT 鉴权与黑名单、IP 速率限制、演示沙箱会话隔离与自动清理

## 架构

```
Browser (Vue 3 SPA)
    │  REST API + SSE (带断线恢复 seq)
    ▼
Spring Boot 3（静态资源 + /api）
    ├── MySQL 8           业务主数据、Transactional Outbox (async_task)、Agent 状态机与事件日志
    ├── Redis 7           热点缓存、并发防重、滑动窗口限流、JWT 黑名单
    ├── Elasticsearch 8   笔记全文 BM25 检索（不可用时自动无缝降级至 MySQL LIKE）
    ├── MinIO             笔记多媒体与附件对象存储
    ├── OpenAI 兼容 API    Chat Completions、Agent 决策、意图识别与主题提取
    └── Prometheus        系统运行时与业务关键链路可观测性度量
```

- **部署**：多阶段 Docker 构建将前端产物打包集成至后端 JAR，单镜像对外提供 SPA 与 REST/SSE API；`docker-compose.yml` 完整编排 App、MySQL、Redis、Elasticsearch、MinIO。
- **异步可靠性**：笔记保存/删除等变更在业务事务内同步写入 `async_task` Outbox 表，后台 Worker 以带租约机制安全拉取、批量执行，应用崩溃或重启任务不丢不重。
- **Agent 状态机**：Agent 执行全生命周期建模（`CREATED` → `RUNNING` → `WAITING_APPROVAL` → `SUCCEEDED`/`FAILED`），事件单调递增编号存储，前端断线可按 `afterSeq` 补发缺失事件。
- **搜索与容灾**：首选 Elasticsearch BM25 高效检索，结合熔断探测与自动降级机制，ES 异常时无缝切换至 MySQL 数据库查询，保障服务高可用。
- **可观测性**：暴露 `/actuator/prometheus` 端点，采集异步任务积压量、Agent 运行耗时与首 Token 延迟、搜索降级次数、缓存命中率等度量。

## 技术栈

**前端** · Vue 3 · TypeScript · Vite · Element Plus · Vditor

**后端** · Java 17 · Spring Boot 3 · MyBatis-Plus · MySQL 8 · Redis 7 · Elasticsearch 8 · MinIO · Micrometer Prometheus

## 快速部署

```bash
cp .env.example .env   # 填入密码、JWT、AI 配置
docker compose up -d --build
```

## 本地开发

依赖：JDK 17、Node 22、Docker（可选）

```bash
cp .env.example .env
docker compose up -d mysql redis elasticsearch minio

# 后端
./mvnw spring-boot:run

# 前端
cd frontend && npm ci && npm run dev
```

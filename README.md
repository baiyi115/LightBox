<p align="center">
  <img src="docs/logo.svg" width="72" alt="LightBox" />
</p>

<h1 align="center">LightBox</h1>

<p align="center">个人知识库：Markdown 笔记、全文搜索与 AI Agent。</p>

## 功能

- Markdown 笔记编辑、自动保存、历史版本
- 文件夹 / 页面树 / 标签 / 回收站 / 分享
- 关键词搜索
- AI Agent：知识检索、笔记引用、受控写操作
- 图片上传
- 公开演示沙箱与管理后台

## 架构

```
Browser (Vue SPA)
    │  REST + SSE
    ▼
Spring Boot（静态资源 + /api）
    ├── MySQL      主数据、关键词搜索
    ├── Redis      缓存、限流、JWT 黑名单
    ├── MinIO      笔记图片
    └── OpenAI 兼容 API   Agent / 摘要等
```

- **部署**：多阶段 Docker 将前端构建产物打进后端 `static`，单 JAR 对外提供 SPA 与 API；`docker compose` 附带 MySQL、Redis、MinIO。
- **后端分层**：`controller` → `service`（note / search / agent / ai / demo / storage）→ `mapper` / entity。
- **搜索**：MySQL 关键词检索。
- **Agent**：Chat Completions + tool calling，SSE 流式输出；工具含 `search_notes`、`get_note_content`、`list_folders`，以及需用户确认后才落库的 `create_note` / `update_note`。
- **安全**：JWT 鉴权，用户数据隔离；演示沙箱有配额与能力限制。

## 技术栈

**前端** · Vue 3 · TypeScript · Vite · Element Plus · Vditor

**后端** · Java 17 · Spring Boot 3 · MyBatis-Plus · MySQL 8 · Redis · MinIO

## 快速部署

```bash
cp .env.example .env   # 填入密码、JWT、AI 配置
docker compose up -d --build
```

## 本地开发

依赖：JDK 17、Node 22、Docker

```bash
cp .env.example .env
docker compose up -d mysql redis minio

# 后端
./mvnw spring-boot:run

# 前端
cd frontend && npm ci && npm run dev
```

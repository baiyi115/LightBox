<p align="center">
  <img src="docs/logo.svg" width="72" alt="LightBox" />
</p>

<h1 align="center">LightBox</h1>

<p align="center">个人知识库：Markdown 笔记、全文搜索与 AI Agent。</p>

## 功能

- Markdown 笔记编辑、自动保存、历史版本
- 文件夹 / 页面树 / 标签 / 回收站 / 分享
- 关键词搜索（可选 Elasticsearch，默认 MySQL 降级）
- AI Agent：知识检索、笔记引用、受控写操作
- 图片上传
- 公开演示沙箱与管理后台

## 技术栈

**前端** · Vue 3 · TypeScript · Vite · Element Plus · Pinia · Vue Router · Vditor · Axios

**后端** · Java 17 · Spring Boot 3 · MyBatis-Plus · Flyway · MySQL 8 · Redis 7 · MinIO · JWT · SpringDoc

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

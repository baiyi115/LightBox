# LightBox 前端

拾光 LightBox 的 Web 前端：一个 Notion 风格的个人 Markdown 知识库界面。

- Vue 3 + `<script setup>` + TypeScript
- Vite 构建
- Element Plus（对话框、抽屉、时间线、消息提示等）
- Vditor（即时渲染 Markdown 编辑器，支持粘贴图片自动上传）
- Pinia 状态管理 + Vue Router 鉴权路由
- Axios 封装（JWT 拦截器、统一 `{code,message,data}` 解包、401 自动跳登录）

## 界面结构

顶部工具栏 +（左中右）三栏工作区：

- 左栏：文件夹树（无限层级）+ 标签列表，支持新建/重命名/删除，点击筛选笔记
- 中栏：当前筛选下的笔记列表，支持新建、置顶、删除
- 右栏：Vditor 编辑器，标题 + 正文，防抖自动保存，图片粘贴走后端上传接口
- 顶部「搜索 / AI 问答」：全文搜索（高亮）与 AI 问答（带引用来源）双 Tab
- 编辑器内「历史版本」：时间线展示笔记版本，可预览与一键恢复

## 环境要求

- Node.js 18+（开发使用 Node 24）
- 后端 LightBox 已启动在 `http://localhost:8088`

## 本地开发

```bash
cd frontend
npm install
npm run dev
```

默认访问 `http://localhost:5173`。

### 后端联调（CORS）

前后端独立部署，通过 CORS 联调。后端需允许前端源，已在 `application.yaml` 中通过
`lightbox.cors.allowed-origins` 配置（默认包含 `http://localhost:5173`）。
若前端端口有变，同步修改该配置即可。

前端请求的后端地址通过环境变量控制：

- 开发环境 `.env.development`：`VITE_API_BASE_URL=http://localhost:8088/api`
- 生产环境 `.env.production`：按部署实际地址填写

## 构建

```bash
npm run build
```

产物输出到 `dist/`，可用任意静态服务器托管，或交由 Nginx 反向代理到后端。

```bash
npm run preview
```

本地预览构建产物。

## 目录结构

```
src/
├── api/          # 各模块接口封装（auth/note/folder/tag/search/file）
│   └── http.ts   # axios 实例、拦截器、统一 request<T>
├── components/   # FolderTree / FolderTreeItem / NoteList / NoteEditor
│                 # / SearchDialog / HistoryDrawer
├── router/       # 路由与登录守卫
├── stores/       # auth（登录态）/ workspace（三栏共享状态）
├── styles/       # 全局样式与 Notion 风格配色变量
├── types/        # 与后端 DTO/VO 对应的 TypeScript 类型
└── views/        # LoginView（登录注册）/ WorkspaceView（三栏工作区）
```

## 说明

- 搜索与 AI 问答依赖后端 Elasticsearch；未启动时后端返回 503，前端会给出提示。
- AI 问答依赖后端配置 `lightbox.ai.enabled=true` 及模型密钥。
- 图片上传依赖后端 MinIO 配置。

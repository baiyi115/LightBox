# LightBox 前端

拾光 LightBox 的 Web 前端：一个 Notion 风格的个人 Markdown 知识库界面。

- Vue 3 + `<script setup>` + TypeScript
- Vite 构建
- Element Plus（对话框、抽屉、时间线、消息提示等）
- Vditor（即时渲染 Markdown 编辑器，支持粘贴图片自动上传）
- Pinia 状态管理 + Vue Router 鉴权路由
- Axios 封装（JWT 拦截器、统一 `{code,message,data}` 解包、401 自动跳登录）
- ESLint（flat config）+ Prettier，CI 中校验

## 界面结构

顶部工具栏 + 侧边栏 + 编辑区，右侧按需展开属性 / 历史 / Agent 面板：

- 左侧边栏：无限层级页面树（图标、拖动排序、右键菜单）+ 标签列表 + 回收站入口
- 编辑区：Vditor 编辑器，标题 + 正文，页面图标/封面，防抖自动保存，图片粘贴走后端上传接口
- 顶部「笔记 / 搜索 / AI」：笔记切换弹层、全文搜索（命中片段高亮、路径与更新时间）与 AI 问答（带引用来源）
- 右侧笔记属性：大纲跳转、反向链接、标签、摘要、过时标记、最近处理任务、失败重试与生成/导出
- 「历史版本」：时间线展示笔记版本，可预览、查看文本差异与恢复
- 公开分享：开启前可指定到期时间；已开启时展示期限，关闭后可重新设置
- Agent 审批卡片：展示实际读取版本与提议正文差异，版本冲突时需重新读取并提议
- 账户菜单：导出工作区 ZIP、导入 Markdown 或 ZIP；普通 Markdown ZIP 仅导入文本/目录
- 管理端 AI 配置：索引有效性抽样、当前模型重建任务统计及分页重建

## 环境要求

- Node.js 22（与 Docker 构建阶段一致）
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

## 代码检查与格式化

```bash
npm run lint          # ESLint（TypeScript + Vue 规则）
npm run format        # Prettier 写入
npm run format:check  # Prettier 校验，CI 使用
```

## 目录结构

```
src/
├── api/          # 各模块接口封装（auth/note/tag/search/file/archive/agent/admin）
│   └── http.ts   # axios 实例、拦截器、统一 request<T>
├── components/   # WorkspaceSidebar / PageTree / NoteSwitcher / NoteEditor / NoteInspector
│                 # / SearchDialog / HistoryPanel / NoteAiStatus / TextDiff / AgentPanel
├── composables/  # 确认框、右键菜单、主题、撤销提示、编辑器草稿/表格/封面
├── router/       # 路由与登录守卫
├── stores/       # auth（登录态）/ workspace（侧边栏与编辑器共享状态）
├── styles/       # 全局样式令牌（明暗两套）与管理端样式
├── types/        # 与后端 DTO/VO 对应的 TypeScript 类型
├── utils/        # 时间格式、树操作、下载、toast 等纯函数
└── views/        # LoginView / WorkspaceView / PublicShareView / admin/*
```

## 说明

- 搜索与 AI 问答依赖后端接口；后端不可用时会返回错误提示。
- AI 问答依赖后端配置 `lightbox.ai.enabled=true` 及模型密钥，也可由管理端保存有效配置。
- `TextDiff` 用共同前后文显示新增/删除块，多处编辑会合并展示为一个变更块；正文通过 Vue 文本插值渲染。
- 图片默认保存到后端本地存储，也可切换 MinIO。

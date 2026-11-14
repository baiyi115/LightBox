# 本机 Docker 验收环境

配置日期：2026-11-13。适用于当前电脑上的 LightBox 源码目录，不用于线上部署。

## 启动

在 `D:/Programming/project/LightBox` 目录打开终端，执行：

```bash
docker compose up -d --build --wait --wait-timeout 300
```

首次构建会下载 Node、Maven、JRE 基础镜像及构建依赖，耗时不包含在容器健康检查的等待窗口内。应用镜像会包含当前工作区的前后端代码。构建跳过测试；启动成功不等于 L1—L3 验收通过。

Compose 自动合并根目录的 `docker-compose.yml` 和本机 `docker-compose.override.yml`，读取原有 `.env` 中的数据库、Redis 和 JWT 凭证。无需复制密码或改用另一套环境文件。覆盖文件已加入 Git 忽略，只保留在当前电脑，不随部署配置提交。

查看状态：

```bash
docker compose ps
```

查看应用最近日志：

```bash
docker compose logs --tail 100 lightbox
```

应用入口：`http://localhost:8088`。当前 `.env` 的 `APP_PORT` 为 8088；后续修改该值时入口相应变化。

## 环境边界

| 项目 | 本机配置 |
|---|---|
| Compose 项目名 | `lightbox-local-acceptance` |
| 应用容器 / 镜像 | `lightbox-local-app` / `lightbox:local-acceptance` |
| MySQL 容器 / 镜像 | `lightbox-local-mysql` / `mysql:8.0.39` |
| Redis 容器 / 镜像 | `lightbox-local-redis` / `redis:7.2.5-alpine` |
| 应用监听 | `127.0.0.1:8088`，端口沿用 `.env` 的 `APP_PORT` |
| 数据库监听 | `127.0.0.1:13308` → 容器 3306 |
| Redis 监听 | `127.0.0.1:16379` → 容器 6379 |
| 数据卷 | `lightbox-local-acceptance_mysql_data`、`lightbox-local-acceptance_redis_data`、`lightbox-local-acceptance_uploads_data` |
| 内存上限 | 应用 1024 MiB，MySQL 768 MiB，Redis 192 MiB；不是预分配内存 |
| 时区 | 应用 JVM Asia/Shanghai，MySQL 会话默认 `+08:00` |
| 后端配置 | 保留 prod 打包、JWT 和真实数据库路径；关闭延迟初始化以在启动时暴露装配错误 |
| AI / Embedding | 本次本地覆盖关闭，凭证为空，端点指向容器内 loopback 9 端口；不调用真实模型 |
| RocketMQ | 默认不启动，桥接关闭，移除会触发 starter 的两个环境属性 |
| 存储 | 本地命名卷，不复用原 `.env` 可能指定的图片 bind mount |
| 自动重启 | 关闭，便于发现启动失败并查看原始日志 |

旧的 `lightbox_mysql_data`、`lightbox_redis_data`、`lightbox_minio_data` 与其他项目资源均保持原样。新卷首次启动为空，不包含旧账号、笔记、模型配置或图片。Flyway 负责建表与迁移，不挂载旧 SQL 初始化脚本，也不改已应用迁移。

本机覆盖使用 Compose 的 `!reset` / `!override` 合并语法，已在当前 Docker Compose v5.3.1 上解析通过。运行命令时不要额外指定 `-f docker-compose.yml`，否则会跳过自动合并的本机覆盖；也不要覆盖项目名或开启 `mq` profile。

## 停止与继续

暂停服务并保留容器和数据：

```bash
docker compose stop
```

继续启动已构建的环境：

```bash
docker compose up -d --wait --wait-timeout 300
```

不要添加 `-v` 删除卷，也不需要执行 prune。需要切换回服务器部署配置时，在独立部署目录操作，避免误把本机覆盖带到服务器。

## 当前验证状态

已验证：默认目录下自动合并配置、必需环境变量可解析、项目与卷名隔离、三个端口仅绑定 loopback、AI 和 MQ 配置关闭，以及 `.env` 与本机覆盖的 Git 忽略状态。原有 `.env` 未修改。检查时 8088、13308、16379 均可绑定。

用户已于 2026-11-13 手动启动。应用、MySQL 8.0.39、Redis 7.2.5 均为 healthy；应用 ping 返回 200，Redis 认证 PING 返回 PONG，Flyway V1—V20 全部成功。既有目标数据库套件共 21 项通过，0 失败、0 错误、0 跳过，其中审批期限夹具修正已实际重跑通过。

独立合成账号和数据已验证真实 JWT、跨用户拒绝、引用 current/stale/expired、持久恢复分页和 metadata 脱敏、删除笔记时实际清除证据快照。到期清理使用 mapper 原 SQL，仅将目标表改名为同结构的会话临时表，核对过期移除、未过期保留和其他字段保留；没有调用生产表的全局到期清理，也没有验证定时调度触发。

真实 POST SSE 已验证模型禁用错误路径：HTTP 200 / `text/event-stream`、错误事件、run=FAILED、消息 failed、`EXECUTION_ERROR` 和会话锁释放。没有调用真实模型，也没有把合成持久引用算作模型实际生成。

首次创建测试管理员被自动审批拒绝后未绕过；随后用户手动初始化，`needsSetup=false`，管理员实际登录通过。浏览器复用普通合成账号和已保存夹具，验证当前引用只读原始 Markdown 精确定位、版本变化仅保留历史片段、过期不显示正文；整页加载后恢复同一回答与三条引用，未发送聊天 POST。管理员工作区未写入内容或会话。

后续本地生命周期验收已通过：临时接入 loopback 确定性假模型，正常 SSE 回答保存成功；生成中关闭真实 socket 或整页刷新，任务与消息转取消、锁释放；SIGKILL 应用进程再启动，执行中任务转失败，浏览器读取保存消息、不自动重发，合成待审批提案保留且未执行。不是物理网络断开或生产代理故障，也不是跨进程恢复执行。

结束已恢复本文件原配置：模型与向量关闭，模型凭证为空；应用、MySQL、Redis 健康，数据服务容器和卷保持原样。假模型服务原仅监听本机 4192；此前停止操作被自动审批拒绝，未绕过。用户明确授权后已成功停止，4192 端口关闭，应用、MySQL、Redis 仍全部 healthy。真实模型质量/效率、每日清理调度及生产环境仍未验收。

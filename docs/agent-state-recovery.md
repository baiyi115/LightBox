# Agent 状态恢复契约

范围：单实例的界面状态与已保存消息恢复。**不续跑执行、不重放工具、不自动批准、不重发聊天。** 刷新断开原 POST SSE 时，原任务允许通过协作取消进入 CANCELLED；进程重启将 CREATED/RUNNING 收敛为 FAILED，WAITING_APPROVAL 保留供原审批协议处理。

## 状态分层

| 层 | 含义 | 恢复依据 |
|---|---|---|
| Run | CREATED、RUNNING、WAITING_APPROVAL、SUCCEEDED、FAILED、CANCELLED | agent_run；最近一次不依赖 active_run_id |
| Message | generating、completed、failed、cancelled | agent_message；通过 assistant_message_id 关联 |
| Approval | PENDING、CLAIMED、APPROVED、REJECTED、EXPIRED | agent_pending_action 的归属、状态和期限，不信旧卡片 |
| Connection | POST SSE 是否仍连接 | 只表示传输，不决定成功或失败 |

## 已提交事件游标

`AgentRunEventWriter` 在 REQUIRED 事务内锁定对应 run 行，通过最新锁定读核对历史 MAX(seq)，与持久 last_event_seq 取较大值后递增，同时更新计数并插入事件。在事务 afterCommit 回调才发布带 seq 的事件；外层事务回滚不发布，订阅端断开不撤销已提交事件。

last_event_seq 不随事件过期清理降低，避免清理后复用旧游标。V19 添加消息关联和完整性标记；V20 添加持久序号，并以现存历史事件初始化。V1—V18 不变。旧历史默认 events_complete=false，新 run 显式开启完整记录标志。

持久化失败不产生虚假 seq，异常交由执行链路收尾，并在独立事务标记过程记录不完整。外层回滚时在 afterCompletion 后标记，避免嵌套事务与原行锁自锁。若数据库本身持续不可用，标记与最终消息也可能保存失败，只能记录服务端错误，不能保证离线期间完整恢复。

`answer_delta` 带 runId 但没有持久 seq，不落库，不可补回未保存全文。事件过期清理与“不完整”标记在同一事务中完成。afterCommit 发布可能因线程调度不按网络到达顺序排列，持久查询按 seq 排序；前端不会拿实时 SSE 最大 seq 跳过补查。

## 只读恢复接口

所有响应包在现有 `ApiResponse.data` 中，服务端使用认证用户，验证会话及 run 归属。

- `GET /api/agent/conversations/{id}/recovery`
  - `run`：最近 run 或 null，含 assistantMessageId 与真实状态，包括已终态并释放 active 标记的 run。
  - `highWatermark`：当前已提交且仍可查询的事件最大 seq。
  - `eventsComplete`：过程是否已知完整；不意味着 answer_delta 可恢复。
  - `pendingActions`：该 run 当前 PENDING 且未过期的操作摘要；不领取、执行或自动更新审批。
- `GET /api/agent/runs/{id}/event-page?afterSeq=0&limit=100&throughSeq=...`
  - `events`：升序的原事件响应，其中 payloadJson 为序列化 AgentEvent。
  - `nextSeq`：本页最后事件 seq，无记录则保留请求游标。
  - `hasMore`：固定高水位内是否还有记录；limit 默认 100、最大 200。
  - `highWatermark/eventsComplete`：本页查询时边界及完整性。
  - afterSeq/throughSeq 不允许负数；越界页大小拒绝。
- 旧 `/runs/{id}/events` 保留数组响应，但最多返回 200 条，调用方需要继续按最后 seq 补查；新前端使用 event-page。

快照和分页采用只读 REPEATABLE_READ，单个响应内部以一致性快照读取。跨 HTTP 请求仍可能发生状态变化，不能把多个 GET 宣称成全局原子快照。

## 前端恢复

1. 打开或重开面板、读取历史、流连接结束、网络 online 事件触发查询；状态不明时可以显式刷新。
2. 从最近 run 快照开始，按固定 highWatermark 分页，以 `(runId,seq)` 去重，不接受游标空转或无说明跳页。换 run 重置游标。
3. 活跃 run 每次间隔 2 秒查询，最多 60 次自动快照轮询；这是查询边界，不是任务轮次或 token 上限。暂停查询后可手动刷新，后端任务不因此停止。
4. WAITING_APPROVAL 或终态读取权威消息，替换乐观气泡与临时文字。最新 run 的审批卡片以快照 pendingActions 为准。
5. 过程补查失败时仍尝试读取已保存消息，明确过程未补齐，不自动重试执行。
6. 关闭、会话切换、退出登录或卸载会中止请求；AbortController 与会话代次共同阻止迟到响应污染新会话。

恢复模块只接受 snapshot/page/reconcile 回调，没有 chat、tool、approve 回调。SSE EOF 不再当作成功依据。

## 验证与复跑

- 后端普通回归：`mvn -q spotless:apply package spotless:check`。
- 真实 SQL/事务：`AgentRunEventDatabaseContract` 由 Docker MySQL 8.0.39 和独立本机 MySQL 两种包装复用。外部路径仅接受 `lightbox_l2_test*` 独立 schema；设置 LIGHTBOX_TEST_MYSQL_URL、可选 LIGHTBOX_TEST_MYSQL_USER / LIGHTBOX_TEST_MYSQL_PASSWORD 后运行 `mvn -q -Dtest=AgentRunEventExternalMySqlTest test`。
- 前端机制：在 frontend 运行 `node --experimental-strip-types --test tests/agentRecovery.test.mjs`，依赖 Node 24 的类型擦除，不新增测试框架。
- 浏览器夹具：在 frontend 运行 `node tests/recovery-harness/server.mjs`，仅监听 127.0.0.1:4191，打开该地址。挂载真实 AgentPanel，HTTP 返回独立假数据，非 GET 业务请求拒绝并计数。与真实后端集成测试不同，不包含真实模型。

早期分层结果：2026-11-13 本机 MySQL 9.2.0 验证通过，Flyway 对该较新版本给出未正式验证警告；当时 Docker 未运行，MySQL 8 路径跳过。该历史结果保留，不等于当前仍跳过。

同日后续：Docker MySQL 8.0.39 既有事件/事务及迁移套件共 21 项通过。真实 Spring Boot、Redis、JWT、浏览器与仅本机确定性假模型已验证正常 SSE 完成、生成中关闭真实 socket、浏览器生成中刷新，以及 SIGKILL 应用进程后启动：断连/刷新任务 CANCELLED，重启任务 FAILED，消息与锁相应收尾；恢复 GET 没有重发模型调用。合成 WAITING_APPROVAL 提案在重启后保留，浏览器恢复确认卡片，未批准、未创建笔记。

本轮验证的是单实例本地状态恢复，不是恢复执行。未保存的流式全文不可补回；假模型正常响应不代表真实模型质量或 provider 计费停止。未验证生产代理断网、系统网络黑洞、多实例或部署。验收后已恢复禁用模型配置；此前假服务停止被自动审批拒绝，未绕过。用户明确授权后已成功停止该服务，4192 端口关闭，三容器仍健康。

# 心岛后端、通用模块与网关模块开发计划

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 产品名称 | 心岛 |
| 文档类型 | 后端、通用模块、网关模块开发计划 |
| 文档版本 | v1.1-draft |
| 创建日期 | 2026-07-21 |
| 当前状态 | 开发前规划，关键技术约束已明确，尚未生成业务代码 |
| 关联文档 | `docs/PRD.md`、`docs/design.md` |

## 2. 计划目标

本计划用于指导第一版后端工程、通用基础模块和网关模块建设，目标是把 PRD 中的权限、实时通信、内容审核、预约咨询、TraceId、审计和 Docker 本地运行落到可执行的开发顺序中。

第一版采用 Maven 多模块形式的模块化单体架构：所有后端业务模块在一个 Spring Boot 进程中运行，通过 Maven 模块、应用层接口和领域事件保持边界。入口网关采用 Nginx，不在第一版引入 Spring Cloud Gateway，避免微服务复杂度过早进入项目。

计划中的阶段是路线图，实际开发以“一个主模块一次提交”为执行单位。单次开发只实现一个主模块，允许同时修改该模块必需的父 POM、应用装配、数据库迁移和契约测试，但禁止顺带实现另一个业务模块。

## 3. 总体架构

```mermaid
flowchart LR
    Browser["Vue 3 Web Client"] --> Nginx["Nginx Gateway"]
    Nginx --> Backend["Spring Boot Backend"]
    Backend --> MySQL["MySQL"]
    Backend --> Redis["Redis"]
    Backend --> Storage["Local File Storage"]
    Backend --> Logs["Audit Log / Trace Log"]

    Backend --> Common["Common Modules"]
    Common --> Core["common-core"]
    Common --> Web["common-web"]
    Common --> Security["common-security"]
    Common --> Persistence["common-persistence"]
    Common --> Log["common-log"]
    Common --> RedisCommon["common-redis"]
    Common --> Crypto["common-crypto"]
    Common --> FileCommon["common-file"]
    Common --> Scheduling["common-scheduling"]
```

## 4. 工程目录规划

建议目录：

```text
backend/
  pom.xml
  heart-island-app/
  common/
    common-core/
    common-web/
    common-security/
    common-persistence/
    common-log/
    common-redis/
    common-crypto/
    common-file/
    common-scheduling/
  modules/
    user/
    community/
    moderation/
    messaging/
    counseling/
    notification/
    admin/

gateway/
  nginx.conf
  conf.d/

docker/
  mysql/
  redis/

docs/
  PRD.md
  design.md
  plan.md
```

说明：目录是规划建议，具体创建代码目录需要等用户确认“开始开发”后按模块逐步实施。

## 5. 后端模块计划

### 5.1 后端总体技术选择

| 类别 | 方案 |
|---|---|
| 语言与构建 | Java 21、Maven 3.9+、Maven Wrapper |
| 框架 | Spring Boot 3.x，具体补丁版本由首次工程提交统一锁定 |
| 安全 | Spring Security、JWT、BCrypt |
| API | REST API + STOMP 1.2 over WebSocket，使用 OpenAPI 生成接口文档 |
| ORM | MyBatis-Plus，自定义 SQL 用于锁查询和复杂查询 |
| 数据迁移 | Flyway，所有表结构和权限变更版本化 |
| 数据库 | MySQL 8.x |
| 缓存与短状态 | Redis 7.x |
| 链路追踪 | Spring Boot Actuator + Micrometer Tracing + OpenTelemetry Bridge，W3C Trace Context |
| 测试 | JUnit 5、Spring Boot Test、Spring Security Test、Testcontainers、ArchUnit |
| 文件 | 本地挂载目录 + 文件元数据表 |
| 部署 | Docker Compose 本地运行 |

技术基线一旦在 B-01 锁定，后续只允许通过独立架构决策记录修改，禁止各模块自行替换 ORM、追踪、序列化或 WebSocket 协议。

### 5.2 后端业务模块拆分

| 模块 | 主要职责 | 第一版输出 |
|---|---|---|
| `heart-island-app` | 应用启动、配置装配、模块集成、健康检查 | 可启动的单体后端应用 |
| `user` | 注册登录、个人资料、修改密码、志愿者申请、管理员临时密码重置 | 用户体系和基础角色生命周期 |
| `community` | 帖子、匿名发帖、图片、话题、评论、点赞、收藏、关注 | 倾诉广场核心闭环 |
| `moderation` | 敏感词规则、举报、审核、禁言、封禁、危机事件、匿名身份解锁申请 | 社区治理和高风险流程 |
| `messaging` | 普通私信、匿名问候、匿名聊天、已读状态、会话屏蔽、消息举报 | 实时通信基础能力 |
| `counseling` | 咨询师认证、主页、排班、预约、在线文字咨询、咨询记录、评价 | 咨询师服务闭环 |
| `notification` | 站内通知、未读数、WebSocket 推送、断线补拉 | 用户触达闭环 |
| `admin` | 管理后台聚合接口、审核队列、用户处置、审计查询 | 管理端业务入口 |

### 5.2.1 模块依赖规则

1. `common-*` 不得依赖任何业务模块。
2. 业务模块只能依赖所需通用模块，不直接访问其他业务模块的 Mapper、表实体或内部 Service。
3. 跨业务模块调用通过公开应用接口或持久化 Outbox 事件完成；接口归提供方模块维护，关键通知不得只依赖进程内提交后事件。
4. `admin` 只做管理端用例编排，不复制用户、审核、咨询等模块的业务规则。
5. `heart-island-app` 只负责启动、配置和模块装配，不承载业务逻辑。
6. 使用 ArchUnit 检查模块依赖方向和禁止访问的内部包。

### 5.3 开发前决策门禁 B-00

进入代码开发前必须完成以下确认，并将结果同步回 PRD、数据库设计和 API 文档：

1. 陌生普通私信是否采用“先请求、后聊天”，当前安全建议为采用。
2. 头像和咨询师资质材料的格式、大小与数量限制。
3. 咨询记录的正文范围、保留期限、注销后的匿名化或清理规则。
4. 本地压测机器配置以及 HTTP P95、WebSocket 连接数验收值。
5. 对应模块的数据库设计和 API 契约已经评审；跨模块事件必须明确生产者和消费者。
6. 项目发起人明确发出“开始开发”指令。

### 5.4 单模块开发顺序

| 单元 | 主模块 | 目标 | 主要输出 | 验收点 |
|---|---|---|---|---|
| B-01 | `heart-island-app` | 初始化工程 | 父 POM、应用模块、配置校验、环境变量模板、健康检查 | Maven 构建通过，应用可启动 |
| C-01 | `common-core` | 基础协议 | 响应、错误码、分页、稳定公共类型 | 无 Spring Web 依赖，单测通过 |
| C-02 | `common-persistence` | 持久化基础 | 审计字段、TraceId 自动填充、分页、锁约定 | Testcontainers MySQL 验证通过 |
| C-03 | `common-log` | 追踪与审计 | W3C 上下文、MDC、审计写入、异步传播 | TraceId 可关联日志和审计表 |
| C-04 | `common-web` | Web 基础 | 全局异常、校验、CORS、TraceId 响应 | 所有异常均返回 TraceId |
| C-05 | `common-redis` | Redis 基础 | 缓存、限流、令牌状态、锁接口 | Redis 正常与降级场景可验证 |
| C-06 | `common-security` | 认证授权基础 | Security 过滤链、JWT、权限和所有权接口 | 未认证、无权限、越权可区分 |
| C-07 | `common-crypto` | 字段与文件加密 | AES-256-GCM、信封加密、密钥版本和轮换接口 | 篡改、错密钥和轮换测试通过 |
| C-08 | `common-file` | 文件能力 | 上传校验、本地存储、受控下载、加密材料 | 路径不泄露，越权下载被拒绝 |
| C-09 | `common-scheduling` | 定时任务基础 | 任务锁、幂等执行、重试、任务 Trace | 多次执行不产生重复业务结果 |
| I-01 | `docker` | 本地基础环境 | MySQL、Redis、存储卷、双数据库账号、一次性迁移容器、健康检查和 Secret 模板 | 迁移成功后应用以受限账号启动，数据可持久化 |
| I-02 | `gateway` | 统一入口 | Nginx 静态资源、API、WebSocket、上传和安全头配置 | `nginx -t` 和代理测试通过 |
| U-01 | `user` | 用户认证 | 注册、登录、刷新会话、退出、改密、管理员初始化 | BCrypt、令牌撤销和强制改密可验证 |
| U-02 | `user` | 志愿者角色生命周期 | 志愿者申请、审核状态和角色授予 | 审核前角色不生效 |
| M-01 | `community` | 社区内容 | 帖子、图片、话题、评论、互动和关注 | 社区基础闭环通过 |
| M-02 | `moderation` | 内容治理 | 检测、隔离、举报、禁言、封禁、危机事件 | 权限差异和状态流转通过 |
| M-03 | `moderation` | 匿名身份治理 | 加密关联、解锁申请、超管审批、一次性查看 | 无审批不能解密，查看全量审计 |
| R-01 | `messaging` | 普通私信 | 请求、会话、消息、已读、屏蔽和举报 | 非参与者无法访问或订阅 |
| R-02 | `messaging` | 匿名聊天 | 匿名问候、别名、加密消息和过期清理 | 身份不外露，清理任务幂等 |
| S-01 | `counseling` | 咨询师认证、主页与排班 | 认证申请、材料关联、主页、重复规则、单日调整、具体时间槽 | 审核前不可提供咨询，时间槽生成幂等 |
| S-02 | `counseling` | 预约 | 提交、接受、拒绝、取消和并发控制 | 同一时间槽并发仅一个成功 |
| S-03 | `counseling` | 在线咨询与评价 | 咨询聊天、记录、结束、评价和回复 | 内容隔离，双方权限正确 |
| N-01 | `notification` | 通知闭环 | 通知列表、未读、实时推送和断线补拉 | 未读数准确，离线通知不丢失 |
| A-01 | `admin` | 管理后台接口 | 审核队列、处置入口、管理员管理和审计查询 | 高风险操作权限与审计通过 |
| Q-01 | 全模块验收 | 质量收尾 | 权限、并发、链路、压测、演示数据和部署文档 | PRD 验收场景全部通过 |

同一主模块允许拆成多个更小提交。表中后一单元依赖前一单元时，必须等待前一单元测试和 Git 提交完成后再开始。

## 6. 通用模块计划

### 6.1 通用模块原则

1. 通用模块只沉淀稳定技术能力，不承载具体业务流程。
2. 领域枚举放在各业务模块，公共模块只保留技术枚举和跨模块稳定枚举。
3. 所有入库枚举使用稳定字符串代码，禁止使用 Java ordinal。
4. 取消时限、禁言时长、文件限制和敏感词规则属于业务配置，不硬编码为全局常量。
5. TraceId、审计、异常、权限和脱敏能力必须在第一阶段优先完成，避免后续返工。

### 6.2 common-core

职责：

- 统一响应模型：`code`、`message`、`data`、`traceId`、`timestamp`。
- 错误码模型和错误码分段规范。
- 分页请求、分页响应、排序模型。
- 通用 ID、时间、状态码、请求上下文基础类型。
- 定义只读 `TraceContextView` 接口，供持久化和审计读取当前 Trace，具体实现由 `common-log` 提供。
- 公共工具类只保留确实跨模块复用的稳定能力。

验收：

- 所有业务 JSON REST API 返回统一结构；健康检查、文件流和 OpenAPI 文档按协议返回。
- 错误码具备模块前缀或编号区间，便于定位。
- 业务模块不重复定义通用分页和响应模型。
- `common-core` 不直接依赖 Micrometer、OpenTelemetry 或具体日志框架。

### 6.3 common-web

职责：

- 全局异常处理。
- 参数校验异常处理。
- TraceId HTTP 入口解析和响应写回。
- 请求上下文绑定。
- 统一 CORS、请求体大小和基础 Web 配置。
- WebSocket 握手阶段的上下文接入。
- OpenAPI 的统一错误响应和安全方案声明。

验收：

- 任意异常响应都包含 TraceId。
- 生产响应不暴露堆栈、SQL、类名、文件绝对路径或密钥信息。
- 非法 TraceId 会被丢弃并重新生成。

### 6.4 common-security

职责：

- 短期 Access JWT 的生成、解析和令牌版本校验。
- 不透明 Refresh Token 的哈希存储、轮换、重用检测和令牌族撤销。
- Spring Security 过滤链配置。
- 当前登录用户上下文。
- 角色权限校验。
- 资源所有权校验基础接口。
- BCrypt 密码策略。
- 高风险操作二次校验和审计入口。

验收：

- 未登录、无权限、资源不属于自己三类错误可清晰区分。
- 普通用户不能调用管理员、志愿者、咨询师专属接口。
- 封禁、强制改密和管理员重置密码后旧令牌失效。
- Refresh Token 轮换后旧令牌不能再次使用，检测到重用时撤销对应令牌族。

认证传输约定：

- Access JWT 默认有效期 15 分钟，通过 REST `Authorization: Bearer` 或 STOMP `CONNECT` Header 传输，前端只保存在内存中。
- Refresh Token 默认有效期 7 天，只通过 `HttpOnly`、`SameSite=Lax` Cookie 传输；数据库只保存其 SHA-256 哈希、令牌族、设备会话和过期时间。
- 刷新接口校验 `Origin`，每次刷新同时轮换 Refresh Token；退出、封禁、强制改密和管理员重置密码时撤销全部会话。
- 本地 HTTP 环境允许通过开发配置关闭 Cookie `Secure`，生产配置必须开启，配置差异不得写成业务分支。
- 15 分钟和 7 天均为可配置默认值，不作为散落在代码中的全局常量。

### 6.5 common-persistence

职责：

- 公共审计字段：创建人、更新人、创建时间、更新时间、软删除标记。
- `created_trace_id` 和 `updated_trace_id` 自动填充。
- 分页查询适配。
- 乐观锁字段规范。
- 软删除规范。
- 悲观行锁、唯一约束和状态迁移辅助约定。
- Transactional Outbox 基础模型，在同一事务中保存业务状态和待分发事件，并记录受控生成的 W3C `traceparent`。

验收：

- 核心业务表自动写入创建和更新 TraceId。
- 软删除数据不被普通查询返回。
- 预约使用真实 MySQL 的事务和行锁测试，不以 H2 测试代替。
- 业务事务提交成功时 Outbox 必然存在，回滚时二者都不存在；消费者按事件 ID 幂等处理。

### 6.6 common-log

职责：

- Micrometer Tracing 和 OpenTelemetry Bridge 创建并传播 W3C Trace Context。
- MDC 写入 TraceId、SpanId、UserId 和角色快照。
- 日志脱敏。
- 操作审计统一入口。
- `audit_log` 不可变写入约束。
- 异步任务和 WebSocket 消息链路上下文传播。
- 成功状态变更与对应审计记录在同一数据库事务中提交；失败和拒绝操作使用独立事务记录最小必要信息。

验收：

- 业务日志可按 TraceId 串联请求。
- 审计日志至少记录 TraceId、SpanId、操作者、角色快照、动作、资源类型、资源 ID、结果、错误码、耗时和时间。
- 日志不记录密码、令牌、私信正文、完整咨询内容或资质文件正文。
- HTTP、线程池、定时任务和每条 WebSocket 入站消息都能建立有效 Span；第一版不要求部署外部 Trace Collector。
- 匿名身份解锁、账号封禁和管理员变更等高风险操作在审计写入不可用时必须失败关闭。

### 6.7 common-redis

职责：

- 缓存封装。
- 登录令牌版本和封禁状态缓存。
- 接口限流。
- 短期验证码或临时状态预留。
- 分布式任务锁和通用短时互斥锁封装。
- WebSocket 在线状态和未读推送辅助。

验收：

- 登录、发帖、评论、私信、举报和预约接口具备限流边界。
- Redis 不可用时核心错误可被统一处理。
- 预约正确性只依赖 MySQL 行锁和状态迁移，不依赖 Redis 锁。

### 6.8 common-crypto

职责：

- 提供 AES-256-GCM 字段和字节流加密，不向业务模块暴露低级密码学拼装过程。
- 使用 `SecureRandom` 为每次加密生成 96 位随机 Nonce，同一密钥下禁止复用。
- 定义密文信封：算法版本、主密钥版本、Nonce、密文和认证标签；Java 实现可将标签保存在密文尾部。
- 支持 AAD，将资源类型、资源 ID 和字段用途绑定到密文，防止密文跨记录替换。
- 提供主密钥 `KeyProvider` 和信封加密：随机数据密钥加密正文，主密钥只包裹数据密钥。
- 主密钥从环境变量或 Docker Secret 注入，支持读取旧版本和使用当前版本写入。

使用范围：

- 匿名帖子与真实用户的关联字段。
- 匿名会话的数据密钥和匿名消息正文。
- 咨询师资质文件的数据密钥。
- 咨询消息正文和咨询记录正文；管理员接口不得提供正文解密能力。

验收：

- 相同明文多次加密产生不同密文，Nonce 不重复。
- 任意修改密文、Nonce、AAD 或认证标签都会解密失败并返回受控错误。
- 密钥版本轮换后，新数据使用新版本，旧数据仍可读取；仓库、响应和日志中不出现密钥。
- 解密动作先完成资源权限校验，高风险匿名身份解密还必须验证一次性授权并写入审计。

### 6.9 common-file

职责：

- 文件类型、大小、数量校验。
- 本地文件存储接口。
- UUID 文件名生成。
- 文件访问权限校验。
- 图片、头像、咨询师资质材料的存储策略分离。
- 文件元数据审计字段和 TraceId 写入。

验收：

- 帖子图片限制为最多 9 张，单张不超过 10 MB，仅允许 jpg、png、webp。
- 资质材料加密存储，仅审核人员可访问。
- 文件真实路径不暴露给前端和日志。
- 上传采用“临时文件校验 -> 元数据与业务关联提交 -> 原子移动”流程，失败或超时临时文件可清理。

### 6.10 common-scheduling

职责：

- 提供统一任务注册、任务实例 ID、互斥执行、重试和 Trace 上下文。
- 任务实现留在所属业务模块，通用模块不包含排班或消息清理规则。
- 提供 Outbox 轮询分发基础任务，分发 Span 关联原始 Trace，失败事件采用有上限的退避重试并保留错误 TraceId。
- 咨询模块每天滚动生成未来 60 天的具体时间槽，60 天为可配置默认值，生成逻辑按唯一键保持幂等。
- 消息模块清理已结束满 30 天的匿名会话正文，只保留 PRD 允许的最小审计元数据。
- 失败任务记录错误码和 TraceId，可手动重跑；重跑不得生成重复时间槽或重复删除事件。

验收：

- 同一任务并发触发时只有一个实例执行，Redis 暂时不可用时不会并发写坏业务数据。
- 重复执行时间槽生成任务结果一致，单日特殊调整优先于每周重复规则。
- 匿名消息清理边界时间、批量处理和失败重试均有集成测试。

## 7. WebSocket 实时通信协议

### 7.1 协议与目的地

- 第一版统一使用 STOMP 1.2 over native WebSocket，浏览器端使用 `@stomp/stompjs`，不同时维护另一套聊天协议。
- 握手端点为 `/ws`；客户端发送到 `/app/**`，服务端只向 `/user/queue/**` 推送用户私有消息和通知。
- 普通私信、匿名聊天、咨询聊天使用不同的会话类型、应用目的地和权限校验器，不能只靠前端页面隔离。
- 客户端只能订阅自己的 `/user/queue/**`，禁止订阅任意会话通配目的地。

### 7.2 认证与授权

1. Nginx 对握手执行 Origin 白名单和 IP 级频率限制。
2. 客户端在 STOMP `CONNECT` Header 中发送 Access JWT；服务端通过 `ChannelInterceptor` 验证并绑定用户。
3. 未在限定时间内完成认证的连接主动关闭；连接最长存活到 Access JWT 过期时间，过期后关闭并由客户端刷新令牌后重连。
4. 每条 `SEND` 和 `SUBSCRIBE` 都重新校验目标类型、参与者身份、会话状态和资源所有权。
5. 咨询会话额外校验预约已接受、当前时间允许进入以及用户是预约双方之一。
6. 用户被封禁、强制改密或会话被撤销时，连接注册表主动关闭该用户的在线连接。
7. WebSocket 错误帧返回稳定错误码和 TraceId，不返回堆栈、内部目的地或敏感正文。

### 7.3 消息可靠性

- 客户端消息包含 UUID `clientMessageId`；数据库对 `(conversation_id, sender_id, client_message_id)` 建立唯一约束，用于断线重发幂等。
- 服务端成功鉴权后在同一事务中持久化消息和最小化 Outbox 事件，再于提交后尝试实时推送；不得先推送后落库。
- 服务端返回 `messageId`、会话内递增序号、服务端时间和 TraceId，历史消息按稳定游标分页。
- 在线推送失败不删除已持久化消息，Outbox 分发器负责重试通知，重连后通过会话历史、未读数和通知列表补拉。
- Outbox 只保存事件 ID、事件类型、资源 ID、接收方 ID 和追踪信息，不保存私信、匿名消息或咨询正文。
- 心跳默认 10 秒发送、10 秒接收，具体值配置化；限制单条 STOMP 消息大小并设置发送缓冲和会话空闲超时。

### 7.4 WebSocket Trace

- 握手关联连接 Trace，每条入站 STOMP 消息读取合法 `traceparent` 或创建新 Trace，并建立独立 Span。
- Trace 上下文传播到鉴权、消息持久化、通知和审计写入，消息记录保存其创建 TraceId。
- 不使用用户 ID、会话 ID、邮箱或 IP 生成 TraceId。

## 8. 网关模块计划

### 8.1 网关定位

第一版网关使用 Nginx，职责是本地部署入口、前后端路由、WebSocket 转发、上传限制、基础安全头、TraceId 透传和静态资源服务。它不是独立业务服务，不处理复杂认证授权，也不承担 Spring Security 的权限职责。

### 8.2 Nginx 职责

| 能力 | 计划 |
|---|---|
| 静态资源 | 服务前端构建产物 |
| API 转发 | `/api/` 反向代理到 Spring Boot |
| WebSocket 转发 | `/ws` 转发 `Upgrade`、`Connection`，设置长连接超时并关闭代理缓冲 |
| 文件访问 | 受控代理公开头像和帖子图片，资质材料不直接公开 |
| 上传限制 | 帖子图片上传位置设置 `client_max_body_size 96m`，后端继续校验 9 张和单张 10 MB |
| TraceId 透传 | 请求透传 `traceparent`、`tracestate`；响应透传后端 `X-Trace-Id` |
| 代理信息 | 受控设置 `X-Forwarded-For`、`X-Forwarded-Proto`、`Host`，后端只信任已知代理 |
| 安全头 | 配置 CSP、`X-Content-Type-Options`、`X-Frame-Options`、`Referrer-Policy`、`Permissions-Policy` |
| 限流边界 | 登录、刷新会话和 WebSocket 握手做 IP 级粗限流；用户级限流由后端完成 |
| Docker | 作为 Docker Compose 中的统一入口 |

### 8.3 网关不做

1. 不在第一版引入 Spring Cloud Gateway。
2. 不在 Nginx 中实现业务鉴权。
3. 不在 Nginx 中读取或记录私信正文、咨询正文、密码和资质文件内容。
4. 不直接公开本地存储目录。
5. 不把网关日志作为唯一审计来源，审计以应用侧 `audit_log` 为准。

### 8.4 网关验收

- 浏览器访问网关端口可打开前端页面。
- `/api/` 请求可正确转发到后端。
- WebSocket 能通过网关完成握手、发送和接收消息。
- 上传超过限制时返回明确错误。
- 网关访问日志记录后端响应的 `X-Trace-Id`，但不记录查询参数、Cookie、Authorization Header 或敏感正文。
- Docker Compose 启动后，前端、后端、MySQL、Redis 和 Nginx 能形成完整本地闭环。

## 9. 数据库与迁移计划

第一版数据库迁移脚本按业务能力分批进入，建议顺序如下：

| 批次 | 表范围 |
|---|---|
| D-00 | 审计日志、Outbox、运行账号权限和通用基础表 |
| D-01 | 用户、角色、权限、志愿者申请、令牌版本、刷新会话 |
| D-02 | 文件元数据、加密元数据 |
| D-03 | 帖子、匿名关联、评论、话题、点赞、收藏、关注 |
| D-04 | 敏感词规则、举报、审核记录、禁言、封禁、危机事件、身份解锁申请 |
| D-05 | 普通会话、普通消息、匿名会话、匿名消息、消息举报 |
| D-06 | 咨询师认证、资质材料关联、主页、擅长领域、排班规则、具体时间槽、预约 |
| D-07 | 咨询会话、咨询消息、咨询记录、评价、咨询师回复 |
| D-08 | 通知、通知读取状态 |

数据库规则：

- 每个模块维护自己的 Flyway 脚本，脚本名使用全局递增的 UTC 时间戳版本 `VyyyyMMddHHmmss__module_description.sql`，禁止修改已在共享环境执行过的迁移。
- D-00 中只创建一次 `audit_log`，后续模块只写入资源类型和资源 ID，不重复创建审计表。
- 核心可审计表保存 `created_trace_id` 和 `updated_trace_id`，W3C TraceId 使用 32 位小写十六进制并以 `CHAR(32)` 保存；SpanId 使用 `CHAR(16)`。
- Flyway 使用独立迁移账号，并由 Docker Compose 中的一次性迁移容器执行；后端运行容器不持有迁移账号。应用运行账号对 `audit_log` 只拥有 INSERT 和 SELECT 权限，禁止 UPDATE 和 DELETE。
- `audit_log` 在应用层不提供更新和删除 Mapper，数据库初始化或迁移脚本必须验证运行账号权限。
- 匿名关联、匿名消息正文、咨询师资质材料、咨询消息正文和咨询记录正文使用 `common-crypto` 加密存储。
- 所有时间点按 UTC 保存；第一版排班业务时区为 `Asia/Shanghai`，具体时间槽同时保存本地日期、开始时间和 UTC 时间点。
- 高频关系表是否记录 TraceId 按排障价值控制，避免过度索引。

### 9.1 预约占用模型

`counselor_slot` 保存具体时间槽，并对 `(counselor_id, slot_date, start_time)` 建立唯一约束。时间槽包含 `status` 和可空的 `active_appointment_id`。`appointment` 保存完整历史，同一 `slot_id` 可以存在多条先后发生的已拒绝或已取消记录，不能直接对 `appointment.slot_id` 建永久唯一约束。

提交预约事务：

1. 按时间槽 ID 执行 `SELECT ... FOR UPDATE`。
2. 校验时间槽属于目标咨询师、仍在未来且状态为 `AVAILABLE`。
3. 插入状态为 `PENDING` 的预约记录。
4. 将时间槽更新为 `LOCKED`，并写入新预约的 `active_appointment_id`。
5. 在同一事务写入不含敏感正文的预约通知 Outbox 事件后提交；并发失败返回稳定的预约冲突错误码。

接受、拒绝、取消和完成事务统一先锁定时间槽、再锁定预约，避免不同锁顺序造成死锁。拒绝或取消时，只有当 `active_appointment_id` 仍指向当前预约，才清空占用并将未来时间槽恢复为 `AVAILABLE`。接受预约时保持 `LOCKED`。咨询完成时同时将预约和时间槽更新为 `COMPLETED`。所有状态迁移必须带当前状态条件，受影响行数不为 1 时按状态冲突处理。

数据库唯一时间槽、行锁和条件状态更新构成最终一致性保证；Redis 锁不参与预约正确性。并发测试必须使用 Testcontainers MySQL 和同步起跑的多个真实事务。

## 10. 测试计划

| 类型 | 覆盖重点 |
|---|---|
| 单元测试 | 错误码、权限、状态流转、敏感词、文件校验、加密篡改检测 |
| 集成测试 | Testcontainers MySQL/Redis、登录刷新、TraceId 落库、审计、限流、文件上传 |
| 架构测试 | ArchUnit 验证通用模块与业务模块依赖边界 |
| 权限测试 | 角色越权、资源所有权、STOMP 目的地、匿名解锁、咨询记录访问 |
| 并发测试 | 多事务同时预约一个时间槽，只允许一个成功，失败结果可预测 |
| WebSocket 测试 | CONNECT 鉴权、SEND/SUBSCRIBE 越权、幂等重发、离线补拉、令牌失效 |
| 加密测试 | Nonce 唯一性、AAD 绑定、密文篡改、错密钥、密钥版本轮换 |
| 定时任务测试 | 时间槽重复生成、特殊调整优先级、匿名消息到期清理和失败重试 |
| 事件可靠性测试 | 业务与 Outbox 原子提交、失败重试、重复投递幂等和敏感字段检查 |
| 审计测试 | 运行账号不能更新或删除 `audit_log`，高风险解密操作完整留痕 |
| 部署测试 | `nginx -t`、Docker Compose 一键启动、健康检查和初始化数据 |
| 性能测试 | 按 B-00 确认的机器和指标执行 HTTP、预约并发与 WebSocket 压测 |

## 11. Git 与修改记录规范

每次开发或文档变更都必须形成清晰 Git 记录：

1. 一个提交只对应一个明确主题，例如 `docs: plan backend common and gateway modules`。
2. 每个模块开发前先确认当前工作区状态，避免覆盖用户改动。
3. 每次提交后记录提交哈希、修改文件和验证方式。
4. 不使用破坏性 Git 命令回退用户改动。
5. 后续代码开发按“每次只实现一个模块”的规则推进。

建议提交粒度：

| 类型 | 示例 |
|---|---|
| 文档 | `docs: update backend module plan` |
| 工程骨架 | `build: initialize backend multi-module project` |
| 通用能力 | `feat(common): add global exception handling` |
| 业务模块 | `feat(user): add jwt login flow` |
| 测试 | `test(counseling): cover appointment conflict` |
| 部署 | `build(docker): add local compose environment` |

## 12. 开发门禁

当前计划仅创建文档，不生成后端、通用模块或网关代码。后续只有在项目发起人明确确认“开始开发”后，才进入代码实现阶段。

代码开发必须遵守：

1. 每次只实现一个模块。
2. 开发前说明本次修改范围。
3. 修改后说明变更文件、运行方式和测试结果。
4. 每次变更都使用 Git 提交并报告提交哈希。
5. 不新增未确认需求，不一次性生成整个项目。
6. 开发单元开始前冻结该单元的数据库结构、API 契约、状态流转和权限清单。
7. 涉及安全、加密、匿名身份、预约并发或咨询记录的修改必须包含自动化测试。

## 13. 修改记录

| 日期 | 版本 | 修改内容 | 提交 |
|---|---|---|---|
| 2026-07-21 | v1.0-draft | 创建后端、通用模块和网关模块开发计划 | `7be5cdf` |
| 2026-07-21 | v1.1-draft | 补充加密、追踪、WebSocket、定时任务、预约并发、审计权限和单模块执行计划 | 见 Git 记录 |

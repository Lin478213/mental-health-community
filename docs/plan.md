# 心岛后端、通用模块与网关模块开发计划

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 产品名称 | 心岛 |
| 文档类型 | 后端、通用模块、网关模块开发计划 |
| 文档版本 | v4.3-development |
| 创建日期 | 2026-07-21 |
| 当前状态 | T-01/T-02 技术实现与 T-03 前端页面已交付，Q-02 技术回归进行中；真实 DeepSeek 出站默认关闭，量表授权、供应商数据策略、正式性能及产品/运营/合规决策未关闭 |
| 关联文档 | `docs/PRD.md`、`docs/design.md`、`docs/apidesign.md`、`docs/database.md` |

## 2. 计划目标

本计划用于指导第一版后端工程、通用基础模块、网关和必要前端建设，目标是把 PRD 中的权限、实时通信、内容审核、预约咨询、心理自评量表、DeepSeek 结果解读、TraceId、审计和 Docker 本地运行落到可执行的开发顺序中。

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
    Backend --> DeepSeek["DeepSeek API"]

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

目标目录（已创建的目录使用 `[x]` 标记）：

```text
pom.xml                         [x]
backend/
  heart-island-app/             [x]
  common/
    common-core/                [x]
    common-web/                [x]
    common-security/
    common-persistence/         [x]
    common-log/                 [x]
    common-redis/               [x]
    common-security/            [x]
    common-crypto/             [x]
    common-file/               [x]
    common-scheduling/          [x]
  modules/
    user/
    community/
    moderation/
    messaging/
    counseling/
    notification/
    admin/
    assessment/

gateway/                          [x]
  nginx.conf                   [x]
  conf.d/                      [x]

docker/                         [x]
  mysql/                       [x]
  redis/                       [x]

docs/
  PRD.md
  design.md
  plan.md

frontend/                       [x]
  package.json                 [x]
  src/                         [x]
  public/                      [x]
```

说明：项目发起人已于 2026-07-21 发出开始开发指令。未标记目录仍按单模块门禁逐步创建，禁止预建空业务模块冒充进度。

## 5. 后端模块计划

### 5.1 后端总体技术选择

| 类别 | 方案 |
|---|---|
| 语言与构建 | Java 21、Maven 3.9+、Maven Wrapper |
| 框架 | Spring Boot 3.5.4，已由 B-01 锁定 |
| 安全 | Spring Security、JWT、BCrypt |
| API | REST API + STOMP 1.2 over WebSocket，使用 OpenAPI 生成接口文档 |
| ORM | MyBatis-Plus 3.5.12，自定义 SQL 用于锁查询和复杂查询 |
| 数据迁移 | Flyway 11.20.3，所有表结构和权限变更版本化 |
| 数据库 | MySQL 8.x |
| 缓存与短状态 | Redis 7.x |
| 链路追踪 | Spring Boot Actuator + Micrometer Tracing + OpenTelemetry Bridge，W3C Trace Context |
| 外部 AI 调用 | `assessment` 使用 Spring `RestClient` 调用 DeepSeek 兼容 Chat Completions 接口；连接/读取超时、响应大小、重试和出站域名白名单由配置控制 |
| 测试 | JUnit 5、Spring Boot Test、Spring Security Test、Testcontainers 2.0.2、ArchUnit 1.4.1 |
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
| `assessment` | 量表目录、版本、答题提交、确定性评分、风险规则、历史结果和 DeepSeek 结构化解读 | PHQ-9、GAD-7、WHO-5 测评闭环 |

### 5.2.1 模块依赖规则

1. `common-*` 不得依赖任何业务模块。
2. 业务模块只能依赖所需通用模块，不直接访问其他业务模块的 Mapper、表实体或内部 Service。
3. 跨业务模块调用通过公开应用接口或持久化 Outbox 事件完成；接口归提供方模块维护，关键通知不得只依赖进程内提交后事件。
4. `admin` 只做管理端用例编排，不复制用户、审核、咨询等模块的业务规则。
5. `heart-island-app` 只负责启动、配置和模块装配，不承载业务逻辑。
6. 使用 ArchUnit 检查模块依赖方向和禁止访问的内部包。
7. 每个可运行模块必须通过 Spring Boot AutoConfiguration 或 `heart-island-app` 显式 `@Import` 装配，禁止依赖启动类包扫描偶然发现 Bean。
8. 模块进入“已完成”前必须加入应用依赖或明确记录在 C-10 装配清单；模块内 Flyway 迁移必须通过应用级空库启动测试证明可发现。

### 5.3 开发前决策门禁 B-00

门禁按影响范围分阶段关闭；未关闭项不得进入受其影响的业务单元：

- [x] 项目发起人已明确发出“开始开发”指令。
- [x] 陌生普通私信采用“先请求、后聊天”；接受前不创建正式会话，发起方可取消待处理请求。
- [ ] 在 C-08 前确认头像与咨询师资质材料的格式、大小、数量和恶意文件检测规则。
- [ ] 在 S-03 前确认咨询记录正文范围、保留期限及注销后的匿名化或清理规则。
- [ ] 在 I-01B 前确认审计日志保留期限和到期处置审批流程。
- [ ] 在 M-01/M-02、S-01、N-01 前分别确认社区内容申诉期、资质材料和通知保留期限。
- [ ] 在 M-02 前确认危机求助资源的内容负责人、适用地区、更新频率和不可用降级文案。
- [ ] 在 T-01 前确认 PHQ-9、GAD-7、WHO-5 的权威中文版本、量表版本、授权证据、适用年龄范围和未成年人开放策略。
- [ ] 在 T-02 前确认 DeepSeek 模型版本、区域/数据保留与训练策略、供应商条款、调用预算和单用户配额；未关闭前不得向真实用户发送数据。
- [ ] 在 T-01 前确认量表答案、评分和 AI 解读的保留期限、用户删除语义及注销后的处置方式。
- [x] 在 Q-01 前记录本地压测机器配置并冻结 HTTP P95、WebSocket 连接数和消息延迟指标；结果见 `docs/q01-baseline.md`。正式产品 P95 门槛和 500 长连接目标仍待性能评审确认。
- [ ] 每个业务单元开始前评审该单元数据库、API、状态机、权限和事件契约；不以本总计划替代详细设计。

### 5.4 单模块开发顺序

| 单元 | 主模块 | 状态 | 前置 | 主要输出 | 验收点/证据 |
|---|---|---|---|---|---|
| B-01 | `heart-island-app` | 已完成 | B-00 | 父 POM、应用模块、配置校验、环境变量模板、健康检查 | Java 21 构建及真实健康端点通过；`5738de5` |
| C-01 | `common-core` | 已完成 | B-01 | 响应、错误码、分页、稳定公共类型 | 无 Spring Web 运行时依赖，6 个单测通过；`7fc78c1` |
| C-02 | `common-persistence` | 已完成 | C-01 | 审计字段、Trace 自动填充、逻辑删除、乐观锁、Outbox 基础表 | MySQL 8.4 事务测试通过；`2ea6587`；事件信封修订转 C-02R |
| C-02R | `common-persistence` | 已完成 | C-02 | Outbox `schema_version`、业务发生时间、处理中事件恢复和清理契约 | 向前迁移 `V20260721120000` 通过；旧数据兼容；10 个集成测试覆盖事件信封、租约领取、过期恢复、终态清理；`75c55d8` |
| C-03 | `common-log` | 已完成 | C-02R | OTel Bridge、MDC、审计写入、异步传播、应用装配 | OTel Bridge 经 `@ImportAutoConfiguration` 装配；5 个 `CommonLogIntegrationTest` 通过验证 Trace-日志-数据库关联、异步 Span 传播、失败关闭、成功路径；heart-island-app 应用级装配 + Tracer/DataSource 真实 OTel Span 实测通过；本轮提交 |
| C-04 | `common-web` | 已完成 | C-03 | 全局异常、校验、CORS、Trace HTTP 响应、OpenAPI | `CommonWebIntegrationTest` 6 个用例 + `TraceIdRequestFilterTest` 2 个用例通过；应用级装配验证异常处理器、OpenAPI、X-Trace-Id、合法/非法 W3C `traceparent` 和 MySQL 空库迁移；`46669e0` |
| I-01A | `docker` | 已完成 | C-04 | 开发用 MySQL、Redis、存储卷和健康检查 | `docker compose config` 解析正确；空卷 `up -d` 后 mysql 与 redis 在 `start_period` 内 healthy；镜像 `mysql:8.4.5` 与 `MySQLContainer("mysql:8.4.5")` 一致；restart 后 MySQL 与 Redis 数据仍在；`docker compose down -v` 彻底清理；本轮提交 |
| C-05 | `common-redis` | 已完成 | I-01A | 缓存、限流、令牌状态、锁接口 | common-redis 18 个测试通过：Redis 限流 Lua 固定窗口（allow/limit/窗口复位）、本地令牌桶（容量上限→FALLBACK_UNAVAILABLE）、Fallback 协调（DataAccessException 触发、成功重置计数、阈值后冷却跳过 primary、非 Redis 异常透传）、分布式锁（Redis SET NX + Lua owner-checked release/renew、本地互斥、OWNer-checked release、capacity 上限）；heart-island-app 增加 Testcontainers Redis `redis:7-alpine` 容器、应用级装配断言 `RateLimiter`/`DistributedLock` Bean 存在并可调用；本轮提交 |
| C-06 | `common-security` | 已完成 | C-05 | Security、JWT、刷新令牌、权限、所有权、短期重新认证凭证和超级管理员引导接口 | common-security 49 个测试通过：`PasswordHasher`（BCrypt 哈希/校验/升级判定）、`AccessTokenService`（JJWT 签发/验证/版本撤销/篡改-错 issuer-过期/foreign key）、`RefreshTokenService`（opaque 令牌生成/SHA-256 哈希/常量时间校验/50 token 唯一）、`ReauthTokenService`（5 分钟绑定 user+operation JWT/跨用户/operation 不匹配/过期/foreign key 拒绝）、`JwtAuthenticationFilter`（Mockito 驱动：匿名放行/有效 Bearer 建立认证 principal/版本不匹配-账号禁用-未知 user→TOKEN_REVOKED/篡改 token→TOKEN_INVALID/resolver 角色覆盖 token 角色作为权威）、`SuperAdminBootstrapRunner`（跳过/已存在/创建三路径 + BootstrapSuperAdmin 输入校验）、`SecurityFilterChainIntegrationTest`（AutoConfiguration 装配所有核心 Bean、受保护端点匿名返回 401、健康端点放行 anon、有效 Bearer 通过受保护端点）；heart-island-app 装配断言 `commonSecurityBeansAreWiredAndFunctional` 验证四个核心服务 Bean 存在并可端到端签发/验证 JWT；本轮提交 |
| I-02A | `gateway` | 已完成 | C-06 | HTTP/API 代理、粗限流、Trace 透传和安全头 | `nginx -t` 通过；根路径 200 + 五个安全头（CSP/X-Content-Type-Options/X-Frame-Options/Referrer-Policy/Permissions-Policy）齐全；`/api/...` 反向代理到 backend-stub 返回 `backend-stub-ok` 与 `X-Trace-Id` 透传；客户端 `traceparent: 00-...` 经网关透传到 backend stub 并在响应体出现 `received-traceparent=00-...`；上传 >96 MB 返回 `413`；`/api/auth/login` 与 `/api/auth/refresh` IP 粗限流命中返回 `429`（20r/m + 10r/m，限流状态码显式覆盖为 429）；access_log 仅记 `$remote_addr ... $method $uri ... rt=uct=trace_id=`，不含 query/Cookie/Authorization/正文；本轮提交 |
| C-07 | `common-crypto` | 已完成 | I-02A | AES-256-GCM、信封加密、密钥版本和轮换 | common-crypto 测试覆盖信封往返（encrypt/decrypt 直传 + packEnvelope/unpackEnvelope/self-contained byte[] 列往返）、AAD 错误（resourceType/resourceId/fieldPurpose 三个分量任一不匹配→DECRYPT_FAILED）、密文/Nonce 篡改、未知 keyVersion、未知算法版本、轮换、Nonce 唯一、不同密文、空/null 输入、MasterKey 校验、Spring 属性绑定、非 local/test 空 key fail-fast；heart-island-app 加 `commonCryptoBeansAreWiredAndFunctional` 装配断言验证 EnvelopeCryptoService Bean 存在并端到端 AAD 绑定 AES-256-GCM 往返；JDK 21 `mvn clean verify` 全仓通过；本轮提交 |
| C-08 | `common-file` | 已完成 | C-07 | 上传校验、本地存储、受控下载、加密材料 | common-file 10 个测试通过：文件策略校验（扩展名/MIME/文件头/大小/数量）、路径穿越拒绝、本地相对 key 写读移动删除、`stored_file` MySQL 迁移和索引、TraceId 写入、临时上传→激活→owner-only 读取、非 owner 拒绝、资质材料 packed envelope 加密落盘且可解密；heart-island-app 加 `commonFileBeansAreWiredAndFunctional` 装配断言；JDK 21 `mvn clean verify` 全仓通过；本轮提交 |
| C-09 | `common-scheduling` | 已完成 | C-08 | 任务锁、重试、Outbox 分发、清理框架和任务 Trace | common-scheduling 7 个测试覆盖锁跳过、重试失败记录、锁释放、UTC cutoff/稳定游标/批量上限、Outbox 分发成功/失败、已发布 Outbox 清理；common-persistence 增加 claim SQL 括号回归测试，防止误领 `FAILED next_attempt_at NULL`；JDK 21 模块链 `mvn -pl backend/common/common-scheduling -am test` 通过；本轮提交 |
| C-10 | `heart-island-app` | 已完成 | C-09 | 装配全部 common 模块、AutoConfiguration、应用级空库迁移测试 | app 依赖接入全部已完成 common 模块；`HeartIslandApplicationTest` 覆盖关键 Bean、空库 Flyway 版本与关键表结构；新增 `HeartIslandPackagingIT` 校验 repackaged JAR 的 `BOOT-INF/lib` 与 nested AutoConfiguration/Flyway 资源；JDK 21 `mvn -pl backend/heart-island-app -am verify` 通过；本轮提交 |
| I-01B | `docker` | 已完成 | C-10 | 独立迁移账号、受限运行账号、Secret、一次性迁移容器 | Compose 配置通过；真实 `db-migrate` 容器验证 5 个迁移并执行授权回调；app 账号可读审计、不能读迁移历史且不能更新或删除审计日志 |
| U-01 | `user` | 已完成 | I-01B | 注册、登录、刷新、退出、资料、改密、临时密码、超级管理员引导 | BCrypt、刷新轮换、一次性临时密码、会话撤销、临时密码过期拒绝、强制改密访问门禁、Docker Secret 引导幂等和审计通过；user 模块链与 heart-island-app 真实 MySQL/HTTP 契约测试通过 |
| U-02 | `user` | 已完成 | U-01 | 志愿者申请、审核、组合角色授予与撤销 | 申请状态机、重复提交/重复审核幂等、`NEEDS_INFO` 补充回 `PENDING`、审核通过原子追加 `VOLUNTEER` 且保留已有角色、终态冲突和审计通过；真实 MySQL/HTTP 应用测试通过 |
| M-01 | `community` | 已完成 | U-02 | 帖子、匿名入口、图片、话题、一级评论、互动和关注 | 规范化话题、情绪标签、图片绑定、不可编辑、软删除、所有权和唯一关系约束通过；真实 MySQL/HTTP 应用测试 13 个通过 |
| M-02 | `moderation` | 已完成 | M-01 | 规则检测、隔离、举报、审核、禁言、封禁、危机事件 | 规则命中自动隔离/危机事件、举报合并、审核状态机、志愿者权限、禁言时长、封禁 token 撤销和危机备注通过；真实 MySQL/HTTP 应用测试 14 个通过 |
| M-03 | `moderation` | 已完成 | M-02 | 匿名关联、解锁申请、超管审批、一次性查看 | 管理员申请绑定危机事件、超管二次认证批准、10 分钟一次性授权、成功/失败/重复查看全量记录通过；真实 MySQL/HTTP 应用测试 14 个通过 |
| R-01 | `messaging` | 已完成 | M-03 | 私信请求、会话、消息、已读、屏蔽和举报 | 请求门禁关闭；接受前限发；非参与者无法访问或订阅；REST/真实 MySQL 验收通过，实时通道接入归 I-02B |
| I-02B | `gateway` | 已完成 | R-01 | WebSocket 代理、Origin 白名单、握手限流和长连接配置 | `/api/ws` → 应用 context-path 内 `/api/ws` Upgrade 代理、Origin 拒绝、10 次/分钟 IP 握手限流、关闭缓冲和 1 小时长连接超时已通过容器验收；STOMP CONNECT/SEND/SUBSCRIBE 业务鉴权归消息模块 |
| R-02 | `messaging` | 已完成 | I-02B | 匿名问候、别名、加密消息、退出和到期清理 | 身份不外露，消息幂等，30 天清理任务幂等；真实 MySQL/Redis 应用测试 16 个、打包迁移测试 1 个通过 |
| S-01 | `counseling` | 已完成 | R-02 | 咨询师认证、补材料、主页、排班、单日调整和时间槽 | `HeartIslandApplicationTest` 17 个真实 MySQL/Redis 用例通过：资质加密上传与 owner-only 绑定、认证审核/角色追加、公开主页和槽位、60 天生成幂等、30 分钟粒度与 `CLOSE` 调整；`HeartIslandPackagingIT` 验证 counseling 与 common-file 迁移资源；JDK 21 应用 `verify` 和全仓 `clean verify` 通过；本轮提交 |
| S-02 | `counseling` | 已完成 | S-01 | 预约提交、接受、拒绝、取消和并发控制 | `HeartIslandApplicationTest` 18 个真实 MySQL/Redis 用例通过：`Idempotency-Key` 重放、接受/拒绝、槽位释放、24 小时取消限制和双客户端并发抢槽仅一个成功；预约迁移和打包资源断言通过；JDK 21 应用 `verify` 和全仓 `clean verify` 通过；本轮提交 |
| S-03 | `counseling` | 已完成 | S-02 | 咨询会话、加密消息、记录、结束、评价和回复 | `HeartIslandApplicationTest` 19 个真实 MySQL/Redis 用例通过：咨询时间窗口、会话状态、AES-GCM 消息/记录、客户端消息幂等、参与者隔离、一次评价和一次咨询师回复；咨询专用 STOMP 通道已接入；`HeartIslandPackagingIT` 验证咨询迁移资源；JDK 21 应用 `verify` 和全仓 `clean verify` 通过；本轮提交 |
| N-01 | `notification` | 已完成 | S-03 | 通知列表、分类、未读、实时推送和断线补拉 | `HeartIslandApplicationTest` 20 个真实 MySQL/Redis 用例通过：通知迁移、事件消费幂等、本人列表/未读/已读/目标隔离；`NotificationOutboxPublisher` 接入通用 Outbox 调度并向 `/user/queue/notifications` 推送；`HeartIslandPackagingIT` 验证通知迁移资源；JDK 21 应用 `verify` 和全仓 `clean verify` 通过；本轮提交 |
| A-01 | `admin` | 已完成 | N-01 | 审核队列、处置、认证审核、管理员管理和审计查询 | 管理员/超管分级、二次认证、会话撤销、审计查询和拒绝失败关闭通过 |
| Q-01 | 全模块验收 | 进行中 | A-01 | 权限、并发、链路、压测、演示数据、恢复和部署文档 | 真实 Compose、完整迁移、网关闭环、运行账号权限、恢复演练、STOMP 网关闭环和本地性能基线已有技术证据；“已有证据”不等于正式性能通过；产品/运营/合规待确认项仍未关闭，见 `docs/q01-baseline.md` |
| T-01 | `assessment` | 进行中 | A-01 | 量表目录与版本、PHQ-9/GAD-7/WHO-5 答题、确定性计分、风险规则、结果历史和用户删除 | 技术实现、三套量表计分边界、PHQ-9 第 9 题低总分高风险、本人隔离、密文、请求内容绑定幂等、历史摘要最小暴露、审计和迁移测试通过；量表中文版本与授权门禁待业务方关闭 |
| T-02 | `assessment` | 进行中 | T-01 | DeepSeek 后端客户端、最小数据请求、结构化响应校验、超时/重试/降级、调用限流和用量审计 | 本地评分先返回，AI 通过有界后台队列执行；高风险不出站，响应流式限长，模型行动建议替换为审核文案，结果/调用记录/审计原子提交；真实出站等待供应商门禁 |
| T-03 | `frontend` | 已完成 | T-01、T-02 | 量表入口、逐题作答、评分结果、AI 解读/降级状态、历史记录和安全提示 | `vue-tsc` 与 Vite 构建通过；本地评分与风险提示先展示、解读状态后台轮询、历史详情按需加载；既有真实 API 浏览器验收覆盖桌面和 390px 移动端且无横向溢出 |
| Q-02 | 全模块验收 | 进行中 | T-03 | 新增量表闭环、隐私/合规门禁、Compose 配置、性能和回归测试 | JDK 21 全应用 `verify`、DeepSeek 本地桩、Compose 迁移与健康检查、真实前端闭环已通过；真实 DeepSeek 沙箱、正式性能/无障碍和外部合规门禁待完成 |

同一主模块允许拆成多个更小提交。表中后一单元依赖前一单元时，必须等待前一单元测试和 Git 提交完成后再开始。

### 5.5 状态判定与进度记录

状态只允许使用“待开始、进行中、阻塞、已完成”。“已完成”必须同时满足：主要输出已提交、自动化测试通过、验收点有证据、工作区无该单元遗留修改。仅创建目录、接口或空实现不能标记完成。

| 单元 | 已交付内容 | 验证 | 提交 | 剩余项 |
|---|---|---|---|---|
| I-01B | `docker-compose.yml` 的 Compose Secret、`mysql` 首启账号脚本、`db-migrate` 一次性 Flyway 容器与 `afterMigrate` 权限回调；`.env.example` 和运行文档 | `docker compose config` 与 migrate profile 均通过；真实 Flyway 11.20.3 容器验证 17 个迁移并执行回调；app 账号仅有业务表最小权限，`flyway_schema_history` 查询、`audit_log` 更新和删除均返回权限拒绝 | `0f9d6f4` | 审计日志保留期及到期处置审批仍需法律和运营确认 |
| B-01 | Java 21 多模块父工程、Wrapper、应用启动、配置校验、健康检查 | 3 个测试；真实 `/api/actuator/health` 返回 `UP` | `5738de5` | 无 |
| C-01 | 统一响应、公共错误码、分页排序、TraceId、TraceContextView | 6 个单测；依赖树无 Spring Web | `7fc78c1` | 无；C-04 已完成 HTTP 与 OpenAPI 接入 |
| C-02 | 审计基类、Trace 自动填充、逻辑删除、乐观锁、状态冲突断言、Outbox 基础迁移 | 4 个测试；MySQL 8.4 提交/回滚验证 | `2ea6587` | 由 C-02R 完成事件版本/发生时间/恢复字段扩展；账号权限在 I-01B 验证 |
| C-02R | OutboxEvent 事件信封、`V20260721120000__common_extend_outbox_envelope.sql` 向前迁移、`OutboxDispatcher` 租约领取/恢复、`OutboxProperties` 配置、`CommonPersistenceAutoConfiguration` 装配 | 10 个 Outbox 集成测试 + 2 个原 Persistence 集成测试在 MySQL 8.4 Testcontainers 上通过；信息架构列与租约恢复索引断言通过 | `75c55d8` | 无 |
| C-03 | Micrometer Trace 读取、用户 MDC、异步装饰器、脱敏器、审计写入接口和表迁移 | 5 个单测；全仓构建通过 | `da5ab5c` | C-03R 完成 OTel Bridge 装配、Trace-日志-数据库关联、异步 Span 传播、高风险失败关闭和应用装配实测；`d6aed23` |
| C-03R | `CommonLogAutoConfiguration` + `AutoConfiguration.imports`、OTel Bridge 经 `@ImportAutoConfiguration` 显式装配、`CommonLogIntegrationTest` 5 个集成用例、`HeartIslandApplicationTest` 引入 Testcontainers MySQL + Tracer/DataSource 真实装配断言 | common-log 10 测试 + heart-island-app 应用装配测试在 MySQL 8.4 Testcontainers 上通过；OTel Span traceId 形如 32 hex；audit_log 与 audit_witness_record trace_id 关联成功 | `d6aed23` | 无 |
| C-04 | `common-web` 自动配置、全局异常、校验、CORS、Trace 响应头、OpenAPI 公共 schema、96 MiB 请求体上限 | common-web 8 测试；heart-island-app 5 测试；应用级合法 W3C parent 延续和非法 parent 重建通过 | `46669e0` | 无 |
| I-01A | `docker-compose.yml`（MySQL 8.4.5 + Redis 7-alpine + 命名卷 + 健康检查）、`docker/{mysql,redis}` 配置目录、`.env.example`、`docker/README.md` 镜像版本与 Testcontainers 对齐说明、`docker/mysql/init/README.md` 占位（I-01B 落迁移账号 SQL） | `docker compose config` 解析正确；空卷 `up -d` 后 mysql/redis 健康；MySQL 镜像 `mysql:8.4.5` 与 Testcontainers 一致；`@@time_zone=+00:00`、`@@character_set_server=utf8mb4`、`@@collation_server=utf8mb4_0900_ai_ci`、`@@sql_mode=STRICT_TRANS_TABLES,...`；`docker compose restart mysql/redis` 后写入数据仍在；`down -v` 后卷被清理 | 本轮提交 | I-01B 时引入独立迁移账号、受限运行账号、Secret 与一次性迁移容器 |
| C-05 | `common-redis` 自动配置 + `CommonRedisProperties`（fallback 开关、本地桶/锁容量上限、failure 阈值与冷却）、`RateLimiter`（RedisRateLimiter Lua 固定窗口 + LocalTokenBucketRateLimiter + FallbackRateLimiter 协调）、`DistributedLock`（RedisDistributedLock SET NX + Lua owner-checked release/renew + LocalMutexLock + FallbackDistributedLock）、`AutoConfiguration.imports` 装配 | common-redis 18 个测试通过：`RedisCommonIntegrationTest`（真实 Redis 限流 allow/limit/窗口复位、Redis 分布式锁互斥与 owner-checked release/renew）、`LocalTokenBucketRateLimiterTest`/`LocalMutexLockTest`（本地降级与容量上限）、`FallbackRateLimiterTest`（Mockito 验证 DataAccessException 触发降级、成功重置计数、阈值后冷却跳过 primary、非 Redis 异常透传、本地桶容量→FALLBACK_UNAVAILABLE）；heart-island-app 增加 Testcontainers Redis `redis:7-alpine` 容器、`commonRedisBeansAreWiredAndFunctional` 应用级装配断言；`mvn clean verify` 全仓通过 | 本轮提交 | 业务模块上线时按 §6.11 限流基线各自接入；预约正确性仍只由 MySQL 行锁保证 |
| C-06 | `common-security` AutoConfiguration + `CommonSecurityProperties`（JWT secret/TTL/bcrypt cost）、`AuthErrorCode`（AUTH-401/403 稳定错误码）、`PasswordHasher`（BCrypt）、`AccessTokenService`（JJWT 签发/验证 + `tokenVersion` 撤销 claim）、`RefreshTokenService`（opaque 令牌 + SHA-256 哈希 + 常量时间校验 + 家族/设备）、`ReauthTokenService`（5 分钟 user+operation 绑定凭证）、`AuthenticatedUser` principal + `JwtAuthenticationFilter`（两步验证：先签名/状态/shape，后 `TokenVersionResolver` 活态快照决定版本/角色）、`SecurityFilterChain`（stateless、CSRF disable、`/api/auth/**` 公开、`/api/actuator/health` 放行、其余需认证）、`SuperAdminBootstrapProbe` 接口（user 模块后注入） + `SuperAdminBootstrapRunner` 启动执行 | common-security 49 个测试通过含 `SecurityFilterChainIntegrationTest`（AutoConfiguration 装配、401 匿名拒绝、健康端点放行、有效 Bearer 通过）；heart-island-app 加 `commonSecurityBeansAreWiredAndFunctional` 装配断言验证四个核心服务 Bean 存在并端到端 issue/verify JWT；`mvn clean verify` 全仓通过 | 本轮提交 | `TokenVersionResolver` 由 U-01 user 模块实际注入；当前用回退匿名解析器以使 common-module 阶段自恰；STOMP `CONNECT` 鉴权仍由 R-01 接入同一 filter 与错误码；Refresh Token 家族撤销持久化仍归 U-01 |
| I-02A | `gateway/nginx.conf`（events/http + include conf.d）、`gateway/conf.d/heart-island.conf`（upstream + `limit_req_zone` login 20r/m/refresh 10r/m + `limit_req_status 429` + `log_format heart_island_minimal` 不记 query/Cookie/Authorization/正文 + 五个安全头 + 静态前端 + `/api/` 反向代理 + `/api/auth/login` 与 `/api/auth/refresh` 精确匹配限流 location + `/api/files/images` `client_max_body_size 96m` + `/nginx-health` 自检）、`gateway/snippets/heart-island-proxy.conf`（Host/X-Real-IP/X-Forwarded-For/X-Forwarded-Proto/traceparent/tracestate 透传 + `proxy_pass_header X-Trace-Id` + HTTP 1.1 keepalive + 默认超时）、`gateway/html/index.html` 占位首页、`gateway/stub/nginx.conf` dev-only backend-stub 模拟 backend 回 200 + 固定 `X-Trace-Id` + `/api/echo-traceparent` 回显 `traceparent`；`docker-compose.yml` 加 `nginx` + `backend-stub` service；`gateway/README.md` 说明启动、验收命令与 C-10 时把 stub 换成真实 backend 的步骤 | docker compose 启动后 nginx 健康；`nginx -t` 输出 `syntax is ok / test is successful`；curl 根路径 200 且含全部五个安全头；`/api/...` 反向代理到 backend-stub 返回 `backend-stub-ok` 与响应头 `X-Trace-Id`；客户端 `traceparent` 经网关透传在响应体出现 `received-traceparent=00-...`；上传 >96 MB 返回 `413 Request Entity Too Large`；`/api/auth/login` 30 次 burst 测试中 22 次返回 `429`；access_log 仅记 `$remote_addr ... method uri status bytes rt=uct=trace_id=` 不含 query/Cookie/Authorization/正文 | 本轮提交 | WebSocket 转发 `/api/ws` → 应用 context-path 内 `/api/ws`、Origin 白名单、握手限流、心跳与长连接配置归 I-02B；真实 backend 镜像归 C-10/Q-01，到时把 upstream 从 `backend-stub:8080` 改为 `heart-island-app:8080` 并从 `docker-compose.yml` 删除 `backend-stub` service |

| R-01 | `messaging` | 已完成 | M-03 | `MessagingService`、`MessagingConfiguration`、私信请求/会话/参与者/消息/屏蔽/举报迁移、REST 请求与历史接口 | 应用级真实 MySQL/HTTP 测试 15 个通过：接受前无会话、接受后建会话、非参与者 403、消息序号与 `clientMessageId` 幂等、已读水位、屏蔽门禁、举报幂等；消息正文写入边界保留给后续 STOMP/I-02B |
| I-02B | `gateway` | 已完成 | R-01 | Nginx `/api/ws` WebSocket 入口、上游 `/api/ws` 转发、Origin map、握手限流、Upgrade/Connection 透传、缓冲关闭和长连接超时 | Docker Nginx `nginx -t` 通过；缺失/非法 Origin 返回 403；合法 Origin 到达真实应用 `/api/ws`；10 次/分钟 IP 握手限流；真实 STOMP CONNECT/SUBSCRIBE/SEND 鉴权和私信双端投递通过 |
| R-02 | `messaging` | 已完成 | I-02B | `AnonymousMessagingService`、匿名问候/会话/参与者/消息迁移、随机会话别名、HMAC 查询令牌、AES-GCM 身份和消息密文、退出/屏蔽联动、`AnonymousChatCleanupTask` | `HeartIslandApplicationTest` 16 个真实 MySQL/Redis 用例通过：问候幂等、接受前无会话、参与者隔离、身份/正文密文、消息客户端幂等、退出后拒发、30 天清理和任务注册；`HeartIslandPackagingIT` 验证可执行 JAR 内匿名迁移资源；JDK 21 应用 `verify` 通过 | 本轮提交 | 无 |
| S-01 | `counseling` | 已完成 | R-02 | `CounselingService`、认证申请/资质关联/审核、咨询师主页、领域、重复排班规则、单日 `ADD/CLOSE/REPLACE` 调整、30 分钟槽生成、60 天滚动任务；common-file `content_aad` 向前扩容迁移；公开咨询师查询安全白名单 | `HeartIslandApplicationTest` 17 个真实 MySQL/Redis 用例通过；Flyway 空库迁移至 `20260723171000`；`HeartIslandPackagingIT` 验证 counseling/common-file 嵌套 JAR 迁移资源；JDK 21 应用 `verify` 和全仓 `clean verify` 通过 | 本轮提交 | S-02 负责预约事务、行锁和并发控制 |
| S-02 | `counseling` | 已完成 | S-01 | `appointment` 迁移、用户维度 `Idempotency-Key`、活跃槽唯一生成列、预约列表/详情、提交/接受/拒绝/取消状态机；固定槽位锁顺序和 24 小时取消窗口 | `HeartIslandApplicationTest` 18 个真实 MySQL/Redis 用例通过；真实并发同槽仅一条 `PENDING`；`HeartIslandPackagingIT` 验证预约迁移资源；JDK 21 应用 `verify` 和全仓 `clean verify` 通过 | 本轮提交 | S-03 负责咨询会话、消息、记录和评价 |
| S-03 | `counseling` | 已完成 | S-02 | `ConsultationService`、咨询会话/消息/记录/评价迁移、REST 记录/评价接口、咨询专用 STOMP 通道；会话数据密钥包裹和消息/记录 AES-GCM AAD | `HeartIslandApplicationTest` 19 个真实 MySQL/Redis 用例通过：时间窗口、消息与记录加密、客户端幂等、参与者隔离、一次评价/回复；应用 `verify`、全仓 `clean verify` 和 Docker 配置校验通过 | 本轮开发 | 无；N-01 开始通知与 Outbox 消费 |
| N-01 | `notification` | 已完成 | S-03 | `NotificationService`、通知和 `event_consumption` 迁移、通知列表/未读/已读/目标接口、Outbox 消费幂等和 `/user/queue/notifications` 实时推送 | `HeartIslandApplicationTest` 20 个真实 MySQL/Redis 用例通过：重复事件只生成一条通知、消费幂等、接收者隔离、未读准确、已读和目标接口；应用 `verify`、全仓 `clean verify`、Docker 配置和 diff 检查通过 | 本轮开发 | 无；A-01 开始管理员后台 |
| A-01 | `admin` | 已完成 | N-01 | 管理仪表盘、用户查询、志愿者/咨询师申请队列、举报最小上下文与处置、审计/身份解锁查询、超管二次认证、创建管理员临时密码、角色变更与管理员禁用/启用 | `HeartIslandApplicationTest` 21 个真实 MySQL/Redis 用例通过：普通用户后台拒绝、管理员查询、错误密码/错操作二次认证拒绝、临时密码不入审计、角色授予/撤销、禁用后 token 撤销；`HeartIslandPackagingIT` 验证 admin 嵌套 JAR；Method Security 拒绝稳定映射为 403；JDK 21 应用 `verify` 通过 | 本轮开发 | Q-01 进行全模块验收 |
| Q-01 | 全模块验收 | 进行中 | A-01 | 真实应用镜像、Compose 迁移链、Nginx 闭环、部署与恢复说明 | 隔离 `heart-island-q01` Compose 项目从空卷执行 17 个迁移；MySQL/Redis/Nginx 健康、应用经网关 `/api/actuator/health` 返回 `UP`；运行账号在 59 张业务表具备显式 DML 白名单，读取迁移历史和更新审计日志均被拒绝；SQL 备份导入独立恢复库后仍有 17 条 Flyway 历史；网关演示脚本完成注册、登录、发帖、点赞和关注；默认 Compose 的 `frontend-smoke.ps1` 于 2026-07-24 通过 9 项检查，`stomp-smoke.ps1` 同日通过非法 Origin、认证 CONNECT、订阅授权和双端消息投递（详见 `docs/q01-baseline.md`） | `de3344f`、`0f9d6f4` | 冻结压测机器和 P95/WebSocket 指标，完成正式负载验收；关闭 B-00 产品确认项 |
| T-01 | `assessment` | 进行中 | A-01 | `ScaleCatalog`、评分/风险规则、加密提交与详情、摘要历史、本人删除、两批 Flyway 迁移和 REST API | assessment 10 个单测与应用真实 MySQL/Redis API 用例通过；PHQ-9 总分 1 时第 9 题仍返回 `HIGH`；幂等键内容冲突为 409；跨用户查询/解读/删除均为 404；历史不返回答案或解读正文 | 本轮开发 | 冻结权威中文版本、授权证据、适用年龄和数据生命周期后方可生产开放 |
| T-02 | `assessment` | 进行中 | T-01 | `DeepSeekInterpretationClient`、结构化 Schema/安全校验、静态降级、出站白名单/超时/流式响应上限、后台调度、调用元数据、原子解释领取和双层限流 | 本地 HTTP 桩 7 个合约测试通过；高风险零出站；超大响应提前中止；诊断性/危险建议转 `FALLBACK`；可展示行动建议和免责声明来自服务端审核文案；应用测试断言幂等重放 AI 调用数保持 1 | 本轮开发 | 供应商条款、区域/保留/训练策略、预算和真实沙箱验收未关闭，禁止真实用户数据出站 |
| T-03 | `frontend` | 已完成 | T-01、T-02 | `AssessmentWorkspace.vue`、类型/API 客户端、主导航、量表目录、逐题表单、结果/高风险/降级/历史/删除状态和 Vite 开发代理 | `npm run build` 通过；提交后先展示本地评分和高风险提示，再轮询后台解读；历史仅加载摘要、打开详情时按需取回正文；既有桌面与 390px 浏览器证据保持有效 | 本轮开发 | 无；正式产品无障碍审计归 Q-02 |
| Q-02 | 全模块验收 | 进行中 | T-03 | assessment 应用装配、迁移/授权、Compose 镜像、DeepSeek 桩、前后端回归与视觉证据 | JDK 21 `mvnw -pl backend/heart-island-app -am verify` 19 模块成功，应用测试 24 项和打包测试 1 项通过；Flyway 迁移、Compose 配置、镜像健康和浏览器闭环通过 | 本轮开发 | 真实 DeepSeek 沙箱、恢复演练、正式性能/无障碍，以及 B-00 量表/供应商/保留期门禁 |
### 5.5.1 前端当前实施状态

前端已不再只是静态演示：`frontend/` 现为 Vue 3 + TypeScript + Element Plus 应用，已接入真实 REST 请求封装、内存 access token 与 HttpOnly Refresh Cookie 刷新、注册/登录、帖子流、评论、点赞、收藏、消息请求、消息历史、通知、咨询师查询和经网关 `/api/ws` 的 STOMP WebSocket。当前用户端技术主流程可运行，但不等同于所有 PRD 角色工作流或最终产品验收均已完成。

当前证据和开放项：

- [x] 源码中已存在前端应用、REST API 客户端和 STOMP 客户端；前端入口与 Nginx 静态资源路径已接入 Compose 镜像构建定义。
- [x] 前端 `npm run build` 已通过 `vue-tsc` 类型检查和 Vite 生产构建；access token 未写入 `localStorage`。
- [x] Docker Compose 前端镜像 smoke 已通过：`docker/q01/frontend-smoke.ps1` 于 2026-07-24 在 `http://localhost:8080` 通过 9 项检查，覆盖 `frontend/dist`、根路径、SPA 深链接、健康端点、注册、登录和 Refresh Cookie、`/users/me`、帖子列表和发帖，以及非法 WebSocket Origin 403。该脚本不包含同源 WebSocket 101 或 STOMP 消息投递；同源实时链路应引用 `stomp-smoke.ps1` 的独立证据。
- [x] 浏览器验收已覆盖桌面和 390px 移动视口：登录恢复、真实帖子、评论弹窗、私信请求入口、消息页和无横向溢出通过；该手工检查不等同于设计文档第 17 节的全尺寸正式验收。
- [ ] 性能 warning：现有 `docs/q01-baseline.md` 只覆盖本地后端健康、WebSocket 握手和 STOMP 消息基线，不是前端 bundle、首屏、页面交互或生产容量结论；产品 P95、500 长连接和前端性能验收仍未确认。
- [ ] 未完成门禁包括 B-00 中文件材料、咨询记录、审计证据、社区申诉、危机资源和业务单元逐项评审等未勾选项，以及设计文档第 17 节尚未完成的正式视觉、无障碍和产品状态验收。
- [x] T-01/T-02 技术实现和 T-03 前端页面已交付；前端明确标注非诊断，本地风险规则优先，开发及默认 Compose 使用静态降级或桩服务。
- [ ] 真实 DeepSeek 出站必须等待供应商数据策略、预算和量表授权门禁；`DEEPSEEK_ENABLED` 默认保持 `false`。
- [ ] 外部合规/产品/运营/性能决策仍待责任方登记并关闭：头像与资质材料规则及恶意文件扫描、咨询记录保留与注销处理、审计证据保留、社区申诉与通知保留、危机资源负责人/地区/更新周期、HTTP/消息 P95 与 500 长连接门槛；范围以 `docs/adr/0003-q01-open-decision-register.md` 为准。本计划不把本地技术验证表述为法律、合规、产品或正式性能批准。

### 5.6 PRD 后端覆盖矩阵

| PRD | 后端单元 | 核心验收 |
|---|---|---|
| F-01 用户与认证 | C-06、U-01、U-02、A-01 | 注册登录、资料、会话轮换、改密、临时密码、角色申请审核 |
| F-02 倾诉广场 | M-01、C-08、N-01 | 帖子、图片、话题、评论、点赞、收藏、关注和通知 |
| F-03 匿名发帖 | C-07、M-01、M-03 | 匿名关联加密、普通接口不泄露身份、授权解锁 |
| F-04 检测、举报与审核 | M-02、M-03、A-01、N-01 | 内容隔离、人工审核、禁言封禁、危机事件、处理通知 |
| F-05 私信与匿名聊天 | R-01、R-02、C-09、N-01 | 请求制私信、STOMP 鉴权、加密匿名消息、举报、到期清理 |
| F-06 咨询师认证与主页 | C-08、S-01、A-01 | 资质加密上传、审核、公开主页、变更后重审 |
| F-07 排班管理 | C-09、S-01 | 重复规则、单日调整、30 分钟槽、60 天幂等生成 |
| F-08 预约、咨询与评价 | S-02、S-03、N-01 | 行锁占用、状态机、咨询隔离、记录加密、一次评价/回复 |
| F-09 站内通知 | C-09、N-01 | Outbox、实时推送、列表补拉、未读数和幂等消费 |
| F-10 通用基础 | B-01、C-01 至 C-10、I-01A/B、I-02A/B | 响应、异常、权限、Trace、审计、Redis、文件、装配和部署 |
| F-11 心理自评量表与 AI 解读 | T-01、T-02、T-03、Q-02 | 三套量表、确定性评分、风险优先、最小数据 DeepSeek 解读、失败降级、历史和隐私隔离 |

Optional 和 Not Included 不得混入第一版：除 F-11 的结构化量表解读外，不接入开放式 DeepSeek 情绪识别、AI 陪伴或危机判断；不接入支付、邮件、短信、音视频或医疗诊断能力。

### 5.7 业务单元冻结清单

| 单元 | 数据与状态机 | REST/STOMP 契约 | 事件生产/消费 | 权限与关键测试 |
|---|---|---|---|---|
| U-01 | 用户、角色权限、刷新会话、令牌版本、临时密码 | `/auth/**`、`/users/me/**` | 生产账号安全和会话撤销事件 | 公开注册登录；本人资料；管理员重置；刷新重用检测 |
| U-02 | 志愿者申请 `PENDING/NEEDS_INFO/APPROVED/REJECTED` | 本人申请/查询/补充，管理员审核 | 生产审核结果，N-01 消费 | 审核者权限、重复审批冲突、授予角色原子性 |
| M-01 | 帖子、匿名关联、图片关联、话题、评论、互动关系 | `/posts/**`、`/topics/**`、`/users/{id}/follow` | 生产互动和关注事件 | 作者所有权、匿名 DTO、唯一点赞收藏关注、游标分页 |
| M-02 | 举报、审核、规则、禁言、封禁、危机事件状态机 | `/reports/**`、`/moderation/**` | 消费内容创建；生产审核和账号处置事件 | 志愿者有限权限、管理员删除封禁、敏感内容先隔离 |
| M-03 | 匿名解锁申请、审批、一次性授权、查看记录 | 独立 `/identity-unlock/**` | 生产高风险审计事件 | 管理员申请、超管审批、授权过期、一次查看、失败关闭 |
| R-01 | 私信请求、参与者、消息、序号、已读、屏蔽、举报 | REST 历史/请求；STOMP 私有队列 | 生产消息和举报事件 | SEND/SUBSCRIBE 每次校验，`clientMessageId` 幂等，最小举报上下文 |
| R-02 | 匿名会话、别名、包裹密钥、密文、结束时间 | 匿名问候 REST；独立 STOMP 目的地 | 生产匿名消息；C-09 清理 | 不返回真实 ID，接受前限发，退出屏蔽，30 天边界测试 |
| S-01 | 认证、材料、主页、领域、重复规则、调整、时间槽 | `/counselors/**`、`/schedules/**` | 生产认证结果和时间槽事件 | 审核前不可服务，材料最小权限，生成和调整幂等 |
| S-02 | 预约六状态、时间槽三状态、活跃占用 | `/appointments/**` | 生产预约全生命周期事件 | 固定锁顺序、条件更新、并发唯一成功、24 小时取消规则 |
| S-03 | 咨询会话、密文消息、记录、评价、回复 | REST 记录/评价；咨询专用 STOMP | 生产开始、结束、评价事件 | 仅预约双方，时间窗口，一次评价/回复，管理员无正文接口 |
| N-01 | 通知、接收者、类型、已读时间、消费幂等键 | `/notifications/**`、`/user/queue/notifications` | 消费所有跨模块用户事件 | 接收者所有权、未读原子更新、重复投递、断线补拉 |
| A-01 | 不复制领域表，仅管理用例编排和查询投影 | `/admin/**` | 调用提供方应用接口 | 管理员/超管分级、高风险二次校验、审计不可用时拒绝 |

### 5.8 API 与事件契约规则

1. REST 基础路径为 `/api`；除健康检查、文件流、OpenAPI 和 `204 No Content` 外，JSON 使用 `ApiResponse`。普通成功返回 `200`，创建返回 `201`，异步接受返回 `202`，删除成功返回 `204` 且无响应体。
2. 分页列表默认 20、最大 100；动态流和消息历史优先稳定游标，后台表格可使用页码。排序字段必须白名单映射，禁止把客户端字段直接拼接 SQL。
3. 写接口接受客户端幂等键的场景必须建立数据库唯一约束；状态冲突返回稳定 `409` 错误码，不把唯一键异常原样暴露。
4. OpenAPI 在 C-04 建立公共错误响应和 Bearer 安全方案；每个业务单元提交时同步请求、响应、错误码和权限说明。
5. 跨模块事件使用 Outbox。事件信封固定包含 `eventId`、`eventKey`、`eventType`、`occurredAt`、`aggregateType`、`aggregateId`、`recipientId`、`traceparent`、`schemaVersion`；消费者以 `eventId` 幂等，生产者以稳定 `eventKey` 防止同一业务动作重复创建事件。
6. 事件载荷只含完成消费所需字段，不包含密码、令牌、私信正文、匿名消息正文、咨询正文或资质文件内容。事件字段破坏性变更必须提升 `schemaVersion`。
7. C-02R 使用新的向前迁移增加 `schema_version` 和 `occurred_at`，不修改已提交的迁移文件。`created_at` 表示 Outbox 记录入库时间，不能代替业务事件发生时间。
8. 分发器领取事件时写入 `PROCESSING`、`locked_by` 和 `locked_at`；超过配置租约仍未完成的事件可重新领取。成功转为 `PUBLISHED`，达到最大重试次数转为 `FAILED`，所有条件更新必须校验当前状态。
9. 匿名资源事件使用随机不透明引用作为 `aggregateId`，不得在同一事件或可直接联查的投影中同时保存匿名资源业务 ID 与真实 `recipientId/actorId`；通知跳转由受保护的加密路由解析。

### 5.9 首版事件目录

| 事件族 | 第一版事件名 | 生产者 | 消费者 | 用途 |
|---|---|---|---|---|
| `user.*` | `user.session-revoked`、`user.account-restricted`、`user.password-reset` | user | messaging、notification、admin | 关闭在线连接、账号安全通知和管理审计 |
| `volunteer-application.*` | `volunteer-application.submitted/approved/rejected` | user | notification、admin | 管理待办和审核结果通知 |
| `community.post.*` | `community.post-created`、`community.comment-created` | community | moderation、notification | 内容检测和评论通知 |
| `community.interaction.*` | `community.post-liked`、`community.user-followed` | community | notification | 点赞和关注通知 |
| `moderation.*` | `moderation.report-submitted/resolved`、`moderation.content-status-changed`、`moderation.crisis-escalated` | moderation | notification、user、admin | 举报结果、内容状态、危机待办和账号处置 |
| `identity-unlock.*` | `identity-unlock.requested/approved/rejected/consumed/expired` | moderation | admin | 高风险审批待办和审计投影，不携带真实身份 |
| `message.*` | `message.created`、`message.reported`、`message.conversation-ended` | messaging | notification、moderation | 新消息、最小举报上下文和匿名清理触发 |
| `counselor-application.*` | `counselor-application.submitted/needs-more-info/approved/rejected` | counseling | notification、admin | 认证待办和审核结果 |
| `appointment.*` | `appointment.submitted/accepted/rejected/cancelled/started/completed` | counseling | notification | 预约全生命周期通知 |
| `consultation.*` | `consultation.ended`、`consultation.reviewed` | counseling | notification | 结束和评价通知 |

事件名称、字段和重试策略在对应生产者单元开始前冻结，N-01 不反向拥有其他模块的业务状态。N-01/A-01 尚未实现时，上游单元只验收 Outbox 原子持久化和契约测试；不得宣称通知已送达或管理待办已生成。消费者上线后必须能安全处理上线前积压且仍在保留期内的事件。

### 5.10 应用装配契约

1. 通用模块通过 `@AutoConfiguration` 和 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 暴露装配入口；业务模块优先由 `heart-island-app` 显式依赖并导入模块配置。
2. 每个模块的配置类必须支持条件装配和配置属性校验，不得扩大根包扫描范围来解决 Bean 不可见问题。
3. 模块完成测试至少包含：模块独立测试、应用上下文装配测试、关键 Bean 存在性测试、配置缺失失败测试。
4. 含 Flyway 脚本的模块必须加入应用运行时依赖，并在应用级 Testcontainers 空库上验证迁移顺序、校验和和表结构。
5. C-10 检查可执行 JAR 的 `BOOT-INF/lib` 和迁移资源，验证 common 模块全部装配；以后每个业务模块提交时同步更新应用依赖和装配测试，不把装配工作推迟到 Q-01。

### 5.11 核心状态机基线

下表是业务单元开始前必须细化的最小状态集合。详细设计必须补充“当前状态、命令、新状态、操作者、条件、数据库条件更新、审计、Outbox”八列。

| 聚合 | 状态 | 关键迁移与约束 |
|---|---|---|
| 志愿者申请 | `PENDING/NEEDS_INFO/APPROVED/REJECTED` | `PENDING` 只能由管理员审核；补充后回到 `PENDING`；通过时申请与组合角色同事务提交 |
| 咨询师认证 | `PENDING/NEEDS_INFO/APPROVED/REJECTED` | 补材料后回到 `PENDING`；真实姓名或材料变更使认证回到 `PENDING`，重新通过前暂停新增服务 |
| 内容 | `visibility=PUBLIC/ISOLATED/DELETED`；`moderation=PASSED/PENDING/REJECTED/CRISIS` | 正常内容为 `PUBLIC+PASSED`；命中规则为 `ISOLATED+PENDING/CRISIS`；软删除不清除审核和审计 |
| 举报 | `PENDING/PROCESSING/RESOLVED/DISMISSED` | 领取时条件更新为 `PROCESSING`；处理动作和原因必填；危机升级由独立危机事件表达 |
| 危机事件 | `OPEN/ASSESSING/ESCALATED/RESOLVED/CLOSED` | 标记后进入评估；解决后记录结论，完成必要跟进后关闭；账号处罚仍由管理员执行 |
| 匿名解锁 | `PENDING/APPROVED/REJECTED/CONSUMED/EXPIRED` | 管理员申请、超管审批；批准后只允许事件范围内一次查看；消费和审计同一受控流程 |
| 私信请求 | `PENDING/ACCEPTED/REJECTED/CANCELLED` | 接受前不创建会话；问候保存在请求表；接收者可拒绝，发起者可取消，状态条件更新保持幂等 |
| 普通私信会话 | `ACTIVE/CLOSED` | 接受请求后创建或重新激活双方唯一会话；关闭后不可发送，新请求通过后可重新激活 |
| 匿名问候 | `PENDING/ACCEPTED/REJECTED/EXPIRED` | 接收者接受后创建匿名会话；过期时间配置化且状态条件更新幂等 |
| 匿名会话 | `ACTIVE/ENDED` | 退出或屏蔽进入 `ENDED`；满 30 天通过 `purged_at` 表达正文与身份映射已清理，审计元数据保留 |
| 时间槽 | `AVAILABLE/LOCKED/COMPLETED/CLOSED` | `CLOSED` 是不进入公开可选列表的内部状态，表示单日关闭/历史保留；修改仅限未来 `AVAILABLE`；占用释放须锁行并校验活跃预约 ID |
| 预约 | `PENDING/ACCEPTED/REJECTED/CANCELLED/IN_PROGRESS/COMPLETED` | 状态迁移遵守 9.1 锁顺序；24 小时内用户不可取消；仅已接受且到时后可开始 |
| 量表提交 | `COMPLETED/DELETED` | 提交必须一次性完成校验、计分、风险判定和结果快照；完成后答案不可修改，重测创建新记录；删除按数据生命周期清理敏感正文 |
| AI 解读 | `PENDING/READY/FALLBACK/FAILED` | 本地评分完成后才能创建；合法响应进入 `READY`，可预期供应商/校验错误进入 `FALLBACK` 并展示静态内容，耗尽可重试错误进入 `FAILED`；状态迁移不改变评分和风险标记 |

### 5.12 PRD 子规则追踪

| 规则 ID | PRD 规则 | 实现单元 | 必测断言 |
|---|---|---|---|
| F01-R01 | 角色可组合 | U-01、U-02、S-01 | 新角色只追加授权，不覆盖已有角色；撤销单个角色不影响其他角色 |
| F01-R02 | 临时密码只展示一次、强制改密、审计原因且不记录密码 | U-01、A-01 | 响应只出现一次；旧令牌失效；未改密只能访问改密/退出接口 |
| F01-R03 | 首个超级管理员安全初始化 | C-06、U-01、I-01B | 仅空系统执行一次；凭据来自 Secret；创建后入口不可重复使用 |
| F02-R01 | 图片最多 9 张、单张 10 MB、仅 jpg/png/webp | C-08、M-01 | 数量、大小、扩展名、MIME、文件签名和原子提交均有反例 |
| F02-R02 | 话题去首尾空白、统一小写并按规范名去重 | M-01 | 大小写和空白变体只能创建一个话题 |
| F02-R03 | 仅一级评论、不支持帖子编辑、删除为软删除 | M-01 | 无回复评论接口；无编辑接口；删除后普通查询不可见且审计保留 |
| F03-R01 | 匿名关联加密且普通角色不可查询 | C-07、M-01、M-03 | 普通用户/志愿者/咨询师/管理员 DTO 和接口均不泄露真实 ID |
| F04-R01 | 志愿者禁言只允许 1/12/24 小时 | M-02 | 其他时长和永久禁言被拒绝；管理员策略单独校验 |
| F04-R02 | 咨询师只能标记/上报危机，不能处罚或解锁身份 | M-02、M-03 | 咨询师调用删除、禁言、封禁、解锁接口均返回 403 |
| F05-R01 | 三类会话的数据和权限隔离 | R-01、R-02、S-03 | 跨类型 ID、历史接口和 STOMP 目的地互访全部拒绝 |
| F06-R01 | 要求补材料，真实姓名/材料变更后重审 | S-01、A-01 | 变更触发 `PENDING`，认证未恢复前不可新增排班或接受预约 |
| F07-R01 | 30 分钟粒度、重复规则和单日调整 | S-01、C-09 | 非 30 分钟输入拒绝；调整优先；重复生成结果一致 |
| F08-R01 | 同槽并发仅一个预约成功 | S-02 | 同步起跑的真实 MySQL 事务只有一个提交成功 |
| F08-R02 | 一次评价和一次咨询师回复 | S-03 | 数据库唯一约束与接口状态冲突双重验证 |
| F09-R01 | 实时推送失败后可从列表补拉 | N-01 | 推送失败不丢 Outbox；重连游标补拉和未读数一致 |
| F11-R01 | 量表分数只能由后端按冻结版本计算 | T-01 | 篡改客户端分数无效；PHQ-9/GAD-7/WHO-5 的最小值、最大值、阈值边界和缺题均有金样测试 |
| F11-R02 | 高风险答案由本地规则优先处理 | T-01、T-03 | PHQ-9 第 9 题命中时无论总分和 AI 状态都展示安全提示；AI 不得覆盖风险级别 |
| F11-R03 | DeepSeek 只接收最小结构化结果 | T-02 | 出站契约不含用户身份、原始答案、自由文本或社区内容；请求/响应正文不进入日志和审计 |
| F11-R04 | AI 失败不影响本地结果 | T-02、T-03 | 超时、429、5xx、非法 JSON、Schema 不符和危险内容均返回本地评分与静态说明，并支持幂等重试 |
| F11-R05 | 历史结果按原版本可复现且仅本人可见 | T-01 | 保存量表/评分规则版本与答案快照；跨用户访问返回 404/403；规则升级不改写历史结果 |

### 5.13 超级管理员引导与管理员生命周期

1. 第一版不暴露公共“创建首个超级管理员”HTTP 接口。I-01B 通过 Docker Secret 注入初始邮箱和一次性密码，由启动引导组件仅在数据库不存在超级管理员时执行。
2. 初始密码使用 BCrypt 入库并设置 `must_change_password=true`；启动日志、审计日志和命令输出不得打印密码。初始化成功后即使 Secret 仍存在也不得覆盖或新建账号。
3. 初始化记录独立审计事件，操作者标记为 `SYSTEM_BOOTSTRAP`。上线流程在成功后移除 Secret，并验证再次启动不会重复执行。
4. 后续管理员只能由超级管理员创建、禁用或调整权限；高风险操作要求近期重新认证、原因、TraceId 和不可变审计。
5. 管理员被禁用、降权或重置密码后，Access Token 版本、Refresh Token 家族和在线 WebSocket 必须同时失效。

### 5.14 错误码分段

| 前缀 | 所属 | 示例范围 |
|---|---|---|
| `COMMON` | common-web/persistence/redis | 参数、未知异常、通用资源、限流和基础设施错误 |
| `AUTH`、`USER` | common-security/user | 未认证、令牌、账号、资料和角色申请 |
| `FILE` | common-file | 上传大小、类型、状态和文件访问错误 |
| `COMMUNITY` | community | 帖子、评论、话题和互动 |
| `MODERATION` | moderation | 举报、审核、危机、处罚和匿名解锁 |
| `MESSAGE` | messaging | 请求、会话、消息、屏蔽和 STOMP 授权 |
| `COUNSELING` | counseling | 认证、排班、预约、咨询和评价 |
| `NOTIFICATION` | notification | 通知、未读和消费幂等 |
| `ADMIN` | admin | 管理用例编排和超管专属操作 |
| `ASSESSMENT` | assessment | 量表目录、答题校验、评分、历史、风险规则和 AI 解读 |

错误码格式固定为 `<PREFIX>-<HTTP_STATUS>-<SEQUENCE>`。已发布错误码不得换义或复用；每个业务单元维护错误码目录并由 OpenAPI 契约测试检查重复值。

### 5.15 危机求助资源配置

1. M-02 只识别规则命中并返回“可能需要更多支持”的非诊断性结果，不宣称平台已联系急救或完成线下救援。
2. 求助渠道由后端只读配置提供，至少包含地区、渠道名称、电话/网址、服务时间、更新时间和内容版本；前端不得自行硬编码另一份来源。
3. 配置内容由明确的运营/合规负责人审核，更新动作写审计但不记录用户内容。地区无匹配资源或配置不可用时，返回经过审核的通用紧急援助文案。
4. 危机提示接口不得把用户正文发送给第三方；规则命中、提示展示和人工事件创建使用同一 TraceId 关联但分别记录最小必要信息。

### 5.16 跨文档契约同步门禁

`PRD.md` 定义产品范围，`plan.md` 定义实施顺序和质量门槛，`database.md` 定义持久化约束，`apidesign.md` 定义外部协议。四份文档出现冲突时不得由实现者自行选择，必须先更新文档并形成同一提交或关联提交。

| 契约 | 统一基线 | 关闭门禁的验证 |
|---|---|---|
| 状态枚举 | 以 5.11 的持久化名称为基线；API 可展示中文文案但传输代码必须一致 | C-04 建立枚举序列化测试；对应业务单元建立数据库 CHECK/条件更新测试 |
| TraceId | 32 位小写十六进制且不能全零；SpanId 为 16 位小写十六进制 | C-03/C-04 对请求、响应、日志和数据库做契约测试；业务模块沿用该契约 |
| WebSocket 路径 | 对外统一 `/api/ws`，Nginx 转发到应用上下文内握手端点；STOMP 目的地不带 HTTP 上下文前缀 | I-02B 通过浏览器兼容客户端执行握手和目的地测试 |
| Outbox | 以 5.8 的事件信封和 C-02R 向前迁移为准 | C-02R 同步 `database.md` 表结构；C-03/C-09 验证迁移、恢复和消费 |
| 分页 | 社区流/消息历史用游标，后台表格用页码；默认 20、最大 100 | C-01 模型测试 + C-04 OpenAPI 公共 schema；业务单元补充具体查询测试 |
| 错误码 | 使用 5.14 前缀和稳定格式，不把所有业务冲突折叠成 `COMMON-409-001` | 每个业务模块做错误码唯一性和 OpenAPI 快照测试 |

本轮已同步 PRD 状态、状态枚举、TraceId/UUID 示例、匿名通知目标、Outbox 字段、时间槽内部状态和迁移范围。后续发现差异时必须重新打开对应门禁，不能由实现者自行选择某一份文档。

### 5.17 量表与 DeepSeek 实施契约

T-01 开始前同步更新 `docs/apidesign.md` 与 `docs/database.md`。计划中的接口草案为：

1. `GET /api/assessments/scales`：返回已发布量表摘要、题数、预计耗时、适用范围和版本。
2. `GET /api/assessments/scales/{code}`：返回指定发布版本的题目、选项与作答说明，不向前端暴露可用于伪造结果的可信评分入口。
3. `POST /api/assessments/submissions`：接收 `scaleCode`、`scaleVersion`、全部选项和 `Idempotency-Key`，在同一事务内校验、计分、执行风险规则并保存不可变结果快照。
4. `GET /api/assessments/results/{resultId}` 与 `GET /api/assessments/results`：仅本人读取单次结果和历史列表。
5. `POST /api/assessments/results/{resultId}/interpretation`：对同一结果幂等创建或重试解读；返回 `PENDING/INTERPRETING/READY/FALLBACK/FAILED` 状态，不重复计分。
6. `DELETE /api/assessments/results/{resultId}`：按已确认的数据生命周期执行本人删除；审计只保留不含答案和解读正文的最小元数据。

评分引擎以 `(scale_code, scale_version, scoring_version)` 选择不可变规则。PHQ-9 与 GAD-7 按各题选项分值求和，WHO-5 按冻结版本计算原始分及百分制换算分；最终阈值、题目文本和风险选项以授权/版本门禁关闭后的金样数据为准，不在代码中散落硬编码。

DeepSeek 调用在本地结果提交成功后执行，不占用计分事务。出站 DTO 只包含量表代码/版本、总分、可选分量表分、分级、风险标记、语言和提示词版本。响应必须通过固定 JSON Schema：`summary`、`disclaimer`、`suggestions[]`、`seekProfessionalHelpWhen[]`；服务端追加经审核的安全提示，模型不得生成或覆盖危机资源。配置至少包含 `base-url`、`model`、Secret 引用、连接/读取超时、最大响应字节、最大重试次数和单用户配额；生产环境缺少密钥时禁用 AI 解读但保留本地量表能力。

## 6. 通用模块计划

### 6.1 通用模块原则

1. 通用模块只沉淀稳定技术能力，不承载具体业务流程。
2. 领域枚举放在各业务模块，公共模块只保留技术枚举和跨模块稳定枚举。
3. 所有入库枚举使用稳定字符串代码，禁止使用 Java ordinal。
4. 取消时限、禁言时长、文件限制和敏感词规则属于业务配置，不硬编码为全局常量。
5. TraceId、审计、异常、权限和脱敏能力必须在第一阶段优先完成，避免后续返工。

### 6.2 common-core

状态：**已完成**，提交 `7fc78c1`。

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

状态：**已完成**，前置 C-03 已完成；WebSocket 握手将在消息模块接入同一 Trace 上下文契约。

职责：

- 全局异常处理。
- 参数校验异常处理。
- TraceId HTTP 入口解析和响应写回。
- 请求上下文绑定。
- 统一 CORS、请求体大小和基础 Web 配置。
- 为 WebSocket 握手阶段保留同一 Trace 上下文接入契约，具体实现由消息模块接入。
- OpenAPI 的统一错误响应和安全方案声明。

验收：

- 任意异常响应都包含响应头和 envelope 内的 TraceId；common-web 集成测试覆盖校验、业务冲突、未知异常、404 和限流。
- 生产响应不暴露堆栈、SQL、类名、文件绝对路径或密钥信息。
- 非法或全零 W3C `traceparent` 会被丢弃并重新生成；合法 parent 会延续原 TraceId。

### 6.4 common-security

状态：**已完成**，计划单元 C-06，提交 `de35745`。

职责：

- 短期 Access JWT 的生成、解析和令牌版本校验。
- 不透明 Refresh Token 的哈希存储、轮换、重用检测和令牌族撤销。
- Spring Security 过滤链配置。
- 当前登录用户上下文。
- 角色权限校验。
- 资源所有权校验基础接口。
- BCrypt 密码策略。
- 高风险操作二次校验和审计入口。
- 当前密码重新认证和 5 分钟短期凭证；凭证绑定用户与操作类别，不替代 Access Token。

验收：

- 未登录、无权限、资源不属于自己三类错误可清晰区分。
- 普通用户不能调用管理员、志愿者、咨询师专属接口。
- 封禁、强制改密和管理员重置密码后旧令牌失效。
- Refresh Token 轮换后旧令牌不能再次使用，检测到重用时撤销对应令牌族。
- 重新认证凭证过期、跨用户或跨操作类别使用时必须拒绝，高风险操作仍校验 Access Token 和业务权限。

认证传输约定：

- Access JWT 默认有效期 15 分钟，通过 REST `Authorization: Bearer` 或 STOMP `CONNECT` Header 传输，前端只保存在内存中。
- Refresh Token 默认有效期 7 天，只通过 `HttpOnly`、`SameSite=Lax` Cookie 传输；数据库只保存其 SHA-256 哈希、令牌族、设备会话和过期时间。
- 刷新接口校验 `Origin`，每次刷新同时轮换 Refresh Token；退出、封禁、强制改密和管理员重置密码时撤销全部会话。
- 本地 HTTP 环境允许通过开发配置关闭 Cookie `Secure`，生产配置必须开启，配置差异不得写成业务分支。
- 15 分钟和 7 天均为可配置默认值，不作为散落在代码中的全局常量。

### 6.5 common-persistence

状态：**已完成**（C-02 基础范围），提交 `2ea6587`；Outbox 信封兼容由 C-02R 完成，生产账号权限由 I-01B 验收。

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
- 提供悲观锁 SQL、唯一约束和条件状态更新约定，并用真实 MySQL 验证通用事务行为；具体预约行锁并发测试归 S-02，不计入 C-02 完成条件。
- 业务事务提交成功时 Outbox 必然存在，回滚时二者都不存在；消费者按事件 ID 幂等处理。

### 6.6 common-log

状态：**已完成**。C-03R 已补 OTel Bridge、端到端审计关联与应用装配验收，提交 `d6aed23`。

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
- 匿名帖子和匿名评论的创建审计不写真实 `actor_id`，操作者关联只存在于受保护的匿名身份表；普通管理员审计查询不能绕过身份解锁流程。

### 6.7 common-redis

状态：**已完成**，计划单元 C-05，提交 `070d9dc`。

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

状态：**已完成**，计划单元 C-07。

职责：

- 提供 AES-256-GCM 字段和字节流加密，不向业务模块暴露低级密码学拼装过程。
- 使用 `SecureRandom` 为每次加密生成 96 位随机 Nonce，同一密钥下禁止复用。
- 定义密文信封：算法版本、主密钥版本、Nonce、密文和认证标签；Java 实现可将标签保存在密文尾部。
- 支持 AAD，将资源类型、资源 ID 和字段用途绑定到密文，防止密文跨记录替换。
- 提供主密钥 `KeyProvider` 和信封加密：随机数据密钥加密正文，主密钥只包裹数据密钥。
- 主密钥从环境变量或 Docker Secret 注入，支持读取旧版本和使用当前版本写入；非 local/test 环境未显式配置 key 时启动失败。

使用范围：

- 匿名帖子与真实用户的关联字段。
- 匿名会话的数据密钥和匿名消息正文。
- 咨询师资质文件的数据密钥。
- 咨询消息正文和咨询记录正文；管理员接口不得提供正文解密能力。

验收：

- 相同明文多次加密产生不同密文，Nonce 不重复。
- 任意修改密文、Nonce、AAD 或认证标签都会解密失败并返回受控错误。
- 密钥版本轮换后，新数据使用新版本，旧数据仍可读取；仓库、响应和日志中不出现密钥。
- 未知算法版本、错误 key 长度、`current-key-version` 不存在和非 local/test 空 key 均在测试中拒绝。
- 解密动作先完成资源权限校验，高风险匿名身份解密还必须验证一次性授权并写入审计。

### 6.9 common-file

状态：**已完成**，计划单元 C-08；头像和资质材料的最终格式/大小/数量/恶意文件检测规则仍作为业务单元前门禁配置化确认，C-08 不硬编码未冻结业务规则。

职责：

- 文件类型、大小、数量校验。
- 本地文件存储接口。
- UUID 文件名生成。
- 文件访问权限校验。
- 图片、头像、咨询师资质材料的存储策略分离。
- 文件元数据审计字段和 TraceId 写入。
- 文件错误码：大小、类型、访问、状态和存储错误使用稳定 `FILE-*` 代码。

验收：

- 帖子图片限制为最多 9 张，单张不超过 10 MB，仅允许 jpg、png、webp。
- 资质材料使用 C-07 packed envelope 加密存储；通用层提供 owner-only 默认访问策略，审核访问由 S-01/A-01 覆盖 `FileAccessPolicy`。
- 文件真实路径不暴露给前端和日志。
- 上传采用“临时文件校验 -> 元数据与业务关联提交 -> 原子移动”流程，失败回滚物理临时文件；超时临时文件通过 `PENDING` 状态和 `created_at` 供 C-09 清理。

### 6.10 common-scheduling

状态：**已完成**，计划单元 C-09。

职责：

- 提供统一任务注册、任务实例 ID、互斥执行、重试和 Trace 上下文。
- 任务实现留在所属业务模块，通用模块不包含排班或消息清理规则。
- 提供 Outbox 轮询分发基础任务，分发 Span 关联原始 Trace，失败事件采用有上限的退避重试并保留错误 TraceId。
- 咨询模块每天滚动生成未来 60 天的具体时间槽，60 天为可配置默认值，生成逻辑按唯一键保持幂等。
- 消息模块清理进入终态满 30 天的匿名问候、消息密文、查询令牌、参与者身份密文和包裹数据密钥，只保留 PRD 允许的非识别性最小审计元数据。
- 失败任务记录错误码和 TraceId，可手动重跑；重跑不得生成重复时间槽或重复删除事件。

已交付：

- 新增 `common-scheduling` 模块，提供 `ScheduledTask`、`ScheduledTaskRegistry`、`ScheduledTaskExecutor`、`scheduled_task_run` 运行记录和稳定 `SCHED-*` 错误码。
- 任务执行统一生成实例 ID，使用 `DistributedLock` 互斥执行；拿不到锁时记录 `SKIPPED_LOCKED`，异常按可配置上限重试并记录错误码、错误摘要和 TraceId。
- 新增 Outbox 分发任务 SPI：通用层负责恢复过期 lease、领取事件、调用 `OutboxEventPublisher`、标记发布或退避失败；业务 payload 读取和投递仍由后续通知/业务模块实现。
- 新增已发布 Outbox 清理任务，默认保留 7 天；永久失败 Outbox 删除仍保留给 A-01 人工确认流程。
- 新增 `CleanupTask`/`CleanupTaskRunner`，统一 UTC cutoff、稳定游标、批量上限和幂等循环；匿名消息、刷新会话、临时文件等具体删除规则仍由所属模块后续注册。
- 修复 Outbox claim SQL 优先级，避免 `next_attempt_at IS NULL` 的非 `PENDING` 终态行被误领。

验收：

- 同一任务并发触发时只有一个实例执行；Redis 暂时不可用时最多退化为本 JVM 互斥，业务正确性仍要求唯一键、条件更新和幂等删除兜底。
- 通用清理框架已覆盖 UTC cutoff、稳定游标和批量上限；R-02 已注册匿名会话清理任务并通过真实 MySQL 清理边界、幂等密文删除和调度注册测试。
- 排班 60 天滚动生成、单日特殊调整优先和匿名消息 30 天清理由 S-01/R-02 实现；C-09 不提前写业务规则。

### 6.11 限流基线

以下值是第一版可配置默认值，C-05 通过配置属性集中管理；压测后修改必须记录机器、流量模型和 ADR，禁止业务模块散落硬编码。

| 场景 | 限流键 | 默认阈值 | 超限响应 |
|---|---|---:|---|
| 登录 | IP + 规范化邮箱，同时限制单 IP | 5 次/分钟/组合键，20 次/分钟/IP | `429` + `Retry-After`，响应不暴露账号是否存在 |
| 刷新会话 | 设备会话 + IP | 10 次/分钟 | `429`；检测旧 Refresh Token 重用仍优先撤销令牌族 |
| 注册/临时密码尝试 | IP + 目标账号 | 5 次/10 分钟 | `429`，全部尝试写安全审计摘要 |
| 发帖 | 用户 | 5 次/10 分钟 | `429`，不得丢失已上传临时文件的可清理标记 |
| 评论 | 用户 | 20 次/5 分钟 | `429` |
| 私信/匿名消息 | 发送者 + 会话，同时限制发送者总量 | 30 次/分钟/会话，60 次/分钟/用户 | STOMP 错误帧返回稳定错误码、TraceId 和重试秒数 |
| 举报 | 用户 + 资源 | 10 次/小时/用户，同资源 1 次未结案举报 | 重复举报返回幂等结果，超限返回 `429` |
| 预约提交 | 用户 | 10 次/分钟 | `429`；预约正确性仍只由 MySQL 约束和行锁保证 |
| 量表提交 | 用户 | 10 次/小时 | `429`；已完成的本地结果不受 DeepSeek 限流影响 |
| AI 解读创建/重试 | 用户 + 结果 ID，同时限制用户日总量 | 3 次/结果、20 次/日 | 返回已有状态或 `429`；幂等重放不得重复调用和计费 |
| WebSocket 握手 | IP | 10 次/分钟 | Nginx 拒绝并记录不含令牌的访问日志 |

Redis 不可用时，单体应用切换到有容量上限和过期时间的本地令牌桶，并产生告警和审计摘要；本地限流器也不可用时，受限写接口与认证接口返回 `503` 失败关闭，公开读取和健康检查不受影响。Redis 或本地限流器均不得参与预约唯一性、权限判断或消息持久化正确性。

### 6.12 数据生命周期与清理责任

| 数据 | 第一版基线 | 到期动作 | 责任单元/门禁 |
|---|---|---|---|
| Refresh Token 会话 | 过期或撤销后保留 30 天安全元数据 | 删除令牌哈希和设备明细，保留必要审计 | U-01、C-09 |
| 已发布 Outbox | 发布后 7 天 | 分批删除；审计日志继续保留 | C-02R、C-09 |
| 永久失败 Outbox | 失败后 30 天且已人工确认 | 导出最小错误摘要后删除，不导出敏感载荷 | C-09、A-01 |
| `PROCESSING` Outbox | 超过配置租约，默认 2 分钟 | 原子恢复为 `PENDING` 并增加尝试次数 | C-02R、C-09 |
| 匿名问候、会话正文和身份映射 | 请求或会话结束满 30 天 | 删除问候/消息密文、查询令牌、参与者身份密文和包裹数据密钥，保留不具账号识别能力的最小审计元数据 | R-02、C-09 |
| 上传临时文件 | 创建后 24 小时仍未关联 | 删除临时文件和临时元数据 | C-08、C-09 |
| Refresh/上传清理失败记录 | 30 天 | 成功重试后删除，超限进入管理员任务 | C-09、A-01 |
| 审计日志 | **待法律和运营确认** | 保留期内禁止更新删除；到期处置必须使用独立受控流程 | I-01B 前关闭门禁 |
| 咨询消息和咨询记录 | **待产品、法律和运营确认** | 注销时的保留、匿名化或删除规则随 S-03 契约冻结 | S-03 前关闭门禁 |
| 被拒绝/过期资质材料 | **待法律和运营确认** | 到期删除密文和包裹数据密钥，保留审核结论 | C-08/S-01 前关闭门禁 |
| 软删除帖子、评论和关联图片 | **待内容申诉规则确认** | 保留申诉期后物理清理正文/图片，审核和审计不级联删除 | M-01/M-02 前关闭门禁 |
| 通知 | 默认 180 天，待运营确认 | 分批删除已读通知；未读重要审核/预约通知先转最小审计 | N-01 前确认 |
| 量表答案、评分和 AI 解读 | **待产品、法律和运营确认** | 用户删除或到期时清理答案与解读正文；仅保留不含身份和内容的最小运行/审计元数据 | T-01/T-02 前关闭门禁 |
| AI 调用技术元数据 | 默认 30 天，待合规确认 | 删除供应商请求 ID、Token 用量和错误摘要；不得保存请求/响应正文 | T-02 前确认 |

所有清理任务必须使用 UTC 边界、稳定主键游标、批量上限、任务 TraceId 和幂等条件；删除密钥材料时要验证对应密文已不可恢复。未关闭的保留策略门禁不得以代码默认值代替产品或合规决策。

## 7. WebSocket 实时通信协议

### 7.1 协议与目的地

- 第一版统一使用 STOMP 1.2 over native WebSocket，浏览器端使用 `@stomp/stompjs`，不同时维护另一套聊天协议。
- 应用 context-path 内握手端点为 `/api/ws`，对外统一地址为 `/api/ws`；客户端发送到 `/app/**`，服务端只向 `/user/queue/**` 推送用户私有消息和通知。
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

- 客户端消息包含 UUID `clientMessageId`；普通私信使用 `(conversation_id, sender_id, client_message_id)`，匿名消息使用 `(conversation_id, sender_participant_id, client_message_id)`，咨询消息使用 `(session_id, sender_id, client_message_id)` 唯一约束处理断线重发。
- 服务端成功鉴权后在同一事务中持久化消息和最小化 Outbox 事件，再于提交后尝试实时推送；不得先推送后落库。
- 服务端返回 `messageId`、会话内递增序号、服务端时间和 TraceId，历史消息按稳定游标分页。
- 在线推送失败不删除已持久化消息，Outbox 分发器负责重试通知，重连后通过会话历史、未读数和通知列表补拉。
- Outbox 保存 5.8 定义的完整事件信封、最小 JSON 载荷、重试状态和租约字段，不保存私信、匿名消息或咨询正文。匿名资源事件使用不透明聚合引用，不同时持久化可回连资源 ID 与真实接收者/动作主体。
- 心跳默认 10 秒发送、10 秒接收，具体值配置化；限制单条 STOMP 消息大小并设置发送缓冲和会话空闲超时。

### 7.4 WebSocket Trace

- 握手关联连接 Trace，每条入站 STOMP 消息读取合法 `traceparent` 或创建新 Trace，并建立独立 Span。
- Trace 上下文传播到鉴权、消息持久化、通知和审计写入，消息记录保存其创建 TraceId。
- 不使用用户 ID、会话 ID、邮箱或 IP 生成 TraceId。

## 8. 网关模块计划

### 8.1 网关定位

第一版网关使用 Nginx，职责是本地部署入口、前后端路由、WebSocket 转发、上传限制、基础安全头、TraceId 透传和静态资源服务。它不是独立业务服务，不处理复杂认证授权，也不承担 Spring Security 的权限职责。

实施拆成两个独立验收阶段：I-02A 在 C-06 后完成 HTTP/API、Trace、安全头和登录粗限流；I-02B 在 R-01 后完成 WebSocket、Origin、握手限流、心跳和长连接配置。两个阶段都完成后网关模块才可整体标为已完成。

### 8.2 Nginx 职责

| 能力 | 计划 |
|---|---|
| 静态资源 | 服务前端构建产物 |
| API 转发 | `/api/` 反向代理到 Spring Boot |
| WebSocket 转发 | 对外 `/api/ws` 转发到应用 context-path 内的 `/api/ws` 握手端点，透传 `Upgrade`、`Connection`，设置长连接超时并关闭代理缓冲 |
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

| 批次 | 状态 | 表范围 | 归属单元 |
|---|---|---|---|
| D-00 | 已完成 | Outbox、`audit_log`、`scheduled_task_run`、事件消费幂等表和受限运行账号授权 | C-02R、C-03、C-09、I-01B、N-01 |
| D-01 | 已完成 | 用户、角色、权限、志愿者申请、令牌版本、刷新会话 | U-01、U-02 |
| D-02 | 已完成 | 文件元数据、加密元数据 | C-07、C-08 |
| D-03 | 已完成 | 帖子、匿名身份/路由、评论、图片、话题、情绪标签、点赞、收藏、关注 | M-01 |
| D-04 | 已完成 | 敏感词规则、举报、审核记录、用户处罚、危机事件/备注、身份解锁申请/授权/查看记录 | M-02、M-03 |
| D-05 | 已完成 | 用户屏蔽、私信请求、普通会话/消息、匿名请求/参与者/会话/消息、消息举报 | R-01、R-02 |
| D-06 | 已完成 | 咨询师认证、资质材料关联、主页、擅长领域、排班规则、具体时间槽、预约 | S-01、S-02 |
| D-07 | 已完成 | 咨询会话、咨询消息、咨询记录、评价、咨询师回复 | S-03 |
| D-08 | 已完成 | 通知和通知读取状态；通用事件消费幂等记录归 D-00 | N-01 |
| D-09 | 进行中 | 量表定义/版本/题目/选项、测评提交/加密答案快照/评分结果、风险标记、加密 AI 解读和最小调用元数据 | T-01、T-02 |

数据库规则：

- 每个模块维护自己的 Flyway 脚本，脚本名使用全局递增的 UTC 时间戳版本 `VyyyyMMddHHmmss__module_description.sql`，禁止修改已在共享环境执行过的迁移。
- D-00 中只创建一次 `audit_log`，后续模块只写入资源类型和资源 ID，不重复创建审计表。
- 核心可审计表保存 `created_trace_id` 和 `updated_trace_id`，W3C TraceId 使用 32 位小写十六进制并以 `CHAR(32)` 保存；SpanId 使用 `CHAR(16)`。
- Flyway 使用独立迁移账号，并由 Docker Compose 中的一次性迁移容器执行；后端运行容器不持有迁移账号。应用运行账号对 `audit_log` 只拥有 INSERT 和 SELECT 权限，禁止 UPDATE 和 DELETE。
- `audit_log` 在应用层不提供更新和删除 Mapper，数据库初始化或迁移脚本必须验证运行账号权限。
- 匿名关联、匿名消息正文、咨询师资质材料、咨询消息正文和咨询记录正文使用 `common-crypto` 加密存储。
- 量表逐题答案快照和 AI 解读正文使用 `common-crypto` 按结果 ID 与字段用途绑定 AAD 加密；可检索的总分、分级和风险标记保持结构化，访问权限仅限结果所属用户。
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
| 量表金样测试 | PHQ-9/GAD-7/WHO-5 最小值、最大值、阈值边界、缺题、非法选项、版本复算和高风险题独立触发 |
| AI 契约测试 | 使用本地桩服务验证最小出站字段、JSON Schema、幂等、超时、429/5xx、非法/超大响应、安全校验和静态降级 |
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

### 10.1 分阶段质量门槛

| 阶段 | 必须通过 |
|---|---|
| 每个提交 | Java 21 `mvn clean verify`、格式/静态检查、该模块单元测试、无秘密扫描命中 |
| 通用模块完成 | MySQL/Redis 集成测试、异常与 Trace 端到端测试、ArchUnit 边界检查、C-10 应用装配和空库启动 |
| 每个业务模块完成 | API 契约、状态机、权限正反例、数据库迁移、Outbox 原子性和幂等测试 |
| 实时通信完成 | STOMP CONNECT/SEND/SUBSCRIBE 鉴权、消息幂等、断线补拉、令牌失效关闭连接 |
| 咨询模块完成 | MySQL 真事务并发预约、正文加密、参与者隔离、评价唯一约束 |
| Q-01 | PRD 九个场景、Docker Compose、Nginx、迁移权限、演示数据、压测和恢复演练 |
| 量表模块完成 | 三套量表金样、本人权限、风险优先、版本复算、DeepSeek 桩服务、秘密扫描、出站数据检查和降级测试 |
| Q-02 | PRD F-11 四个新增验收场景、桌面/移动可用性、Compose Secret/禁用 AI 两种配置、回归和性能测试 |

### 10.2 后端第一版完成定义

后端只有在以下条件全部满足时才能标记第一版完成：

1. 5.4 中 B-01 至 A-01 以及 T-01 至 T-03 的全部单元（包含 C-02R、C-10、I-01A/B、I-02A/B）均为“已完成”，不存在跳过的前置单元。
2. PRD Must Have 的 F-01 至 F-11 均有 API、数据库、权限和自动化测试证据。
3. 任意 JSON 错误响应包含 TraceId；TraceId 能关联应用日志、核心记录和不可变审计日志。
4. 密码、令牌、匿名关联、消息正文、咨询正文和资质材料符合各自哈希、加密、脱敏和最小权限规则。
5. 普通私信、匿名聊天、咨询聊天在数据表、目的地和授权规则上相互隔离。
6. 预约并发、Outbox 重试、通知幂等、时间槽生成和匿名消息清理使用真实基础设施验证。
7. Docker Compose 从空数据卷可完成迁移、启动、健康检查和演示流程；应用账号不能修改迁移历史或审计日志。
8. OpenAPI、环境变量说明、错误码目录、事件目录、部署和故障排查文档与代码一致。
9. 量表评分可按版本复算，高风险提示不依赖 DeepSeek；供应商不可用或 AI 被禁用时，用户仍能完成测评并查看本地结果。
10. DeepSeek 密钥不出后端，出站数据不含身份、原始答案或自由文本，调用正文不进入日志、指标或审计。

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

项目已进入开发阶段。当前完成状态以 5.4 和 5.5 为准；本节作为后续所有开发单元的持续门禁。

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
| 2026-07-21 | v1.2-development | 同步实际进度，补充 PRD 覆盖、业务冻结清单、API/事件契约、质量门槛和完成定义 | 见 Git 记录 |
| 2026-07-21 | v1.3-development | 根据复审修正装配、Outbox、验收归属和基础设施顺序，补充状态机、子规则、限流与数据生命周期 | 见 Git 记录 |
| 2026-07-21 | v1.4-development | 同步 PRD、API 和数据库契约，关闭请求制私信决策，修正重新认证、消息幂等、匿名清理、模块表归属、Outbox 和迁移范围 | 见 Git 记录 |
| 2026-07-21 | v1.5-development | C-02R 完成（Outbox 事件信封向前迁移 + 租约/恢复/清理契约，10 个集成测试）；C-03 集成验收完成（OTel Bridge 装配、Trace-日志-数据库关联、异步 Span 传播、高风险失败关闭、应用级 Tracer/DataSource 装配断言） | 本轮提交 |
| 2026-07-21 | v1.6-development | C-04 完成：common-web 自动配置全局异常、校验、CORS、Trace 响应头、OpenAPI 公共 schema 和 96 MiB 请求体上限；应用级验证合法/非法 W3C `traceparent`、异常响应和 MySQL 空库装配 | `46669e0` |
| 2026-07-21 | v1.7-development | 跨文档基线同步 PRD/apidesign 到 v1.2-development（请求制私信、内部 `CLOSED` 槽位、`STORAGE_ROOT`、超管重新认证、匿名清理、big-int-as-string、稳定错误码、审计主体匿名化），关闭 5.16 同步门禁；I-01A 完成：`docker-compose.yml`、`.env.example`、`docker/{mysql,redis}` 配置、健康检查与镜像版本对齐 Testcontainers `mysql:8.4.5`，restart 后 MySQL/Redis 数据持久化通过 | `781a8c6` 文档基线；本轮提交 I-01A |
| 2026-07-22 | v1.8-development | C-05 完成：`common-redis` 自动配置、`RateLimiter`（Redis Lua 固定窗口 + 本地令牌桶 + Fallback 协调，容量上限→FALLBACK_UNAVAILABLE）、`DistributedLock`（Redis SET NX + Lua owner-checked + 本地互斥）、`CommonRedisProperties`（§6.11 默认值）；common-redis 18 测试 + heart-island-app 增加 `redis:7-alpine` Testcontainers 容器与 `commonRedisBeansAreWiredAndFunctional` 装配断言；`mvn clean verify` 全仓通过 | 本轮提交 |
| 2026-07-22 | v1.9-development | C-06 完成：`common-security` AutoConfiguration + `CommonSecurityProperties`（JWT secret/15m access/7d refresh/5m reauth/bcrypt cost）、`AuthErrorCode` 稳定错误码、`PasswordHasher`（BCrypt）、`AccessTokenService`（JJWT + `tokenVersion` 撤销 claim + verifyWithoutVersion/verify 双路径）、`RefreshTokenService`（opaque + SHA-256 + 常量时间 + 设备会话族）、`ReauthTokenService`（5m user+operation 绑定，覆盖 6 个高风险操作类别）、`JwtAuthenticationFilter`（两步验证 + TokenVersionResolver 活态快照决定版本与角色作为权威）、`SecurityFilterChain`（stateless + CSRF disable + 公开端点列表）、`SuperAdminBootstrapProbe/Runner`（user 模块后注入、3 路径跳过/已存在/创建）；common-security 49 测试 + heart-island-app `commonSecurityBeansAreWiredAndFunctional` 端到端装配断言；`mvn clean verify` 全仓通过 | 本轮提交 |
| 2026-07-22 | v2.0-development | I-02A 完成：`gateway/` nginx 配置三段（`nginx.conf`、`conf.d/heart-island.conf`、`snippets/heart-island-proxy.conf`）+ `gateway/html/index.html` 占位首页 + dev-only `gateway/stub/nginx.conf` backend 模拟；`docker-compose.yml` 加 `nginx` + `backend-stub` service；`.env.example` 加 `NGINX_VERSION/GATEWAY_PORT`；`gateway/README.md` 落地启动/验收命令/C-10 接入步骤；验收 `nginx -t` 通过、根路径 200 + 五个安全头、`/api/` 反向代理到 backend-stub 返回 `backend-stub-ok` + 响应 `X-Trace-Id`、`traceparent` 经网关透传在响应体出现、上传 >96 MB 返回 `413`、`/api/auth/login` 与 `/api/auth/refresh` IP 粗限流命中返回 `429`（状态码显式覆盖为 429）、access log 仅记 `method uri status bytes rt=uct=trace_id=` 不含 query/Cookie/Authorization/正文 | 本轮提交 |
| 2026-07-22 | v2.1-development | C-07 完成：新增 `common-crypto` 模块（AES-256-GCM 信封加密、AAD 绑定、密钥版本和轮换、packed envelope）、接入根 POM 与 heart-island-app 装配测试；补非 local/test 空主密钥 fail-fast、Spring 属性绑定测试、未知算法版本拒绝和 `.env.example` 主密钥示例；common-crypto 24 测试 + JDK 21 `mvn clean verify` 全仓通过 | 本轮提交 |
| 2026-07-22 | v2.2-development | C-08 完成：新增 `common-file` 模块（用途策略、扩展名/MIME/文件头/大小/数量校验、本地相对 key 存储、临时上传与激活、owner-only 默认访问策略、`stored_file` 元数据迁移、资质材料 packed envelope 加密落盘）；接入根 POM、heart-island-app 和 `heart-island.file.storage-root`；common-file 10 测试 + 应用装配断言 + JDK 21 `mvn clean verify` 全仓通过 | 本轮提交 |
| 2026-07-22 | v2.3-development | C-09/C-10 收尾：新增 `common-scheduling` 模块（任务注册/互斥锁/重试/`scheduled_task_run`/Outbox 分发与已发布清理任务/cleanup 游标框架）、修复 Outbox claim SQL 优先级并补回归测试、稳定 `LocalMutexLockTest` TTL；heart-island-app 增加 `HeartIslandPackagingIT` 校验 repackaged JAR 的 `BOOT-INF/lib` 与 nested AutoConfiguration/Flyway 资源，补空库关键表结构断言；JDK 21 `mvn clean verify` 全仓通过 | 本轮提交 |
| 2026-07-23 | v2.4-development | U-01 完成：注册/登录/资料/改密、Refresh Cookie 轮换和重用撤销、token version、临时密码原子重置/过期拒绝/强制改密门禁、管理员重置审计、超级管理员 Secret 引导幂等；user 迁移接入 Compose `db-migrate`，应用级真实 MySQL/HTTP 契约测试覆盖认证生命周期；JDK 21 user 模块链与 heart-island-app 13 个测试通过 | `96b069e` |
| 2026-07-23 | v2.5-development | U-02 完成：志愿者申请迁移与状态机、本人提交/补充、管理员审核、审核通过原子追加组合角色、幂等与终态冲突、审核审计；真实 MySQL/HTTP 应用测试扩展至 14 个通过 | 待提交 |
| 2026-07-23 | v2.6-development | M-01 完成：社区帖子、匿名身份加密关联、图片上传与本人绑定、规范化话题、情绪标签、一级评论软删除、点赞/收藏/关注幂等关系；空库迁移与真实 MySQL/HTTP 应用测试 13 个通过 | `6e34cdf` |
| 2026-07-23 | v2.7-development | M-02 完成：规则命中自动隔离、审核案件、举报合并、审核动作、志愿者禁言时长约束、管理员封禁与 token/刷新会话撤销、危机事件和不可变备注；真实 MySQL/HTTP 应用测试 14 个通过 | `3bdb925` |
| 2026-07-23 | v2.8-development | M-03 完成：管理员匿名身份解锁申请、危机事件范围校验、超管二次认证批准、10 分钟一次性授权、AES-GCM AAD 解密、过期/重复/失败查看记录和审计；真实 MySQL/HTTP 应用测试 14 个通过 | `0a0bf86` |
| 2026-07-23 | v2.9-development | R-01 完成：普通私信请求状态机、接受后会话、参与者隔离、消息序号与客户端 ID 幂等、已读水位、屏蔽关闭会话、消息举报幂等；新增 messaging AutoConfiguration、REST 请求/历史/已读/屏蔽/举报接口和 `20260723150000` 迁移；真实 MySQL/Redis 应用测试 15 个通过；下一步进入 I-02B WebSocket 网关 | 待提交 |
| 2026-07-23 | v3.0-development | I-02B 完成：Nginx `/api/ws` → 应用 context-path 内 `/api/ws` Upgrade 代理、严格 Origin 白名单、10 次/分钟 IP 握手限流、长连接超时、关闭代理缓冲和 dev stub 验收；非法/缺失 Origin 403、合法 Origin 上游到达、限流 429、`nginx -t` 通过；下一步进入 R-02 匿名问候与加密会话 | 待提交 |
| 2026-07-23 | v3.1-development | S-03 完成：咨询会话开始/结束状态机、会话数据密钥包裹、咨询消息和记录 AES-GCM 加密、客户端消息幂等、参与者隔离、咨询专用 STOMP CONNECT/SEND/SUBSCRIBE 鉴权、一次评价和咨询师回复；应用级 19 个真实 MySQL/Redis 用例通过；下一步进入 N-01 | 待提交 |
| 2026-07-23 | v3.2-development | N-01 完成：通知表和通用事件消费幂等表、允许事件目录、Outbox 消费、重复投递幂等、本人列表/分类/未读/已读/目标接口、`/user/queue/notifications` 推送和断线补拉；应用级 20 个真实 MySQL/Redis 用例通过；下一步进入 A-01 | 待提交 |
| 2026-07-23 | v3.3-development | A-01 完成：新增 admin 自动配置和管理用例编排，提供仪表盘、用户/申请/举报/审计/解锁查询、举报处置、超管二次认证、管理员创建与一次性临时密码、角色授予/撤销、管理员禁用/启用及会话撤销；补 Method Security 拒绝的稳定 403 映射；应用级 21 个真实 MySQL/Redis 用例和打包测试通过；下一步进入 Q-01 | 待提交 |
| 2026-07-23 | v3.4-development | Q-01 进行中：新增 Java 21 多阶段应用镜像、非 root 启动和持久文件卷；Compose 接入真实应用、完整业务 Flyway 目录、Nginx 上游和 configtree 加密密钥；修复 Redis 仅监听回环导致容器间连接失败；隔离空卷 Compose、运行账号权限和备份恢复演练通过 | 待提交 |
| 2026-07-23 | v3.5-development | Q-01 继续：运行账号授权改为静态 59 表白名单并撤销遗留 schema 级授权；隔离 Compose 重新执行回调，演示脚本经真实网关完成注册、登录、发帖、点赞和关注；文档同步已完成模块与迁移批次状态 | `0f9d6f4`、本轮提交 |
| 2026-07-23 | v3.6-development | 修复真实 WebSocket 闭环：`/api/ws` 正确转发至应用 `/api/ws`，HTTP 握手匿名放行、STOMP CONNECT JWT 鉴权、会话用户持久化、数字用户队列路由和普通消息双端投递通过；新增 `docker/q01/stomp-smoke.ps1`、`docker/q01/baseline.ps1` 和 `docs/q01-baseline.md`。当前基线为 HTTP health P95 32.88 ms、STOMP 消息 P95 12.87 ms；Q-01 仍等待产品/运营/合规决策项 | `2a1220b` |
| 2026-07-23 | v3.7-development | Q-01 技术收口：多阶段 Docker 构建成功，BuildKit Maven 缓存挂载和 `docker/q01/verify-image.ps1` 已加入；镜像摘要 `sha256:e19847...` 经非 root、JAR 模块内容、真实健康端点和 STOMP 网关闭环验证；重复迁移、运行账号权限和全仓 `mvn clean verify` 通过。剩余项仅为外部产品/运营/合规决策登记，见 `docs/adr/0003-q01-open-decision-register.md` | 本轮 |
| 2026-07-23 | v3.8-development | 修复静态前端同源部署的 WebSocket Origin 缺口：Spring STOMP 握手改为读取 `CommonWebProperties`，本地 8080/8088/5173 Origin 由网关和应用统一允许；新增配置单测，重新构建镜像并用 `Origin: http://localhost:8088` 真实 smoke 通过 | `843a13f` |
| 2026-07-24 | v3.9-development | 文档审阅收口：记录默认 Compose 前端 smoke 9 项复跑证据，区分前端 smoke 与 STOMP 实时链路证据；设计第 17 节继续保持正式验收未勾选并记录当前 CSS/尺寸差异；明确 Q-01 性能和产品/运营/合规开放项，记录当前 STOMP smoke 复跑的 PowerShell 本地化兼容性问题 | 本轮文档变更 |
| 2026-07-24 | v3.10-development | 修复 `stomp-smoke.ps1` 非法 Origin 检查对英文异常文本的依赖，改用 HTTP Upgrade 403 探针；默认 Compose 的 STOMP smoke 重新通过非法 Origin、认证 CONNECT、订阅授权和双端消息投递；同步更新 Q-01 证据边界，正式性能及产品/运营/合规决策仍保持开放 | 本轮代码与文档变更 |
| 2026-07-24 | v4.0-development | 规划新增 `assessment` 模块与 T-01/T-02/T-03/Q-02：PHQ-9、GAD-7、WHO-5 确定性计分、版本复算、本地风险规则、DeepSeek 最小数据解读、失败降级、敏感数据加密、前端与验收门禁 | 本轮文档变更 |
| 2026-07-24 | v4.1-development | 完成 assessment 技术实现与前端工作台：三套量表、本地计分/风险、加密历史、DeepSeek 最小数据客户端与降级、幂等/限流、Compose Secret/迁移/权限、桌面与移动端页面；T-01/T-02 生产门禁及 Q-02 正式验收继续开放 | 本轮代码与文档变更 |
| 2026-07-24 | v4.2-development | 修复 assessment 安全审查问题：本地评分与高风险提示先返回、AI 有界后台执行且高风险不出站、出站响应流式限长、模型行动建议替换为审核文案、幂等键绑定请求、AI 落库/审计原子化、历史摘要最小暴露、数据库最小权限及密钥目录默认忽略 | 本轮代码与文档变更 |
| 2026-08-09 | v4.3-development | 继续 Q-02 技术回归：修正 D-09 迁移状态，量表 10 个单测和 19 模块无容器编译打包通过，Compose 静态配置有效；升级锁定的 `postcss`、`nanoid` 和 `brace-expansion` 安全补丁，生产依赖审计恢复为 0；Docker Engine 未启动，完整 Testcontainers/Compose 回归待复跑 | 本轮代码与文档变更 |

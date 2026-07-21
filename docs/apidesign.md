# 心岛 API 接口设计

## 1. 文档说明

| 项目 | 内容 |
|---|---|
| 产品 | 心岛心理健康互助社区 |
| 版本 | v1.2-development |
| 状态 | 开发中 API 契约基线；各业务单元实现前冻结对应章节 |
| 基础路径 | `/api` |
| 协议 | HTTPS REST JSON；实时通信使用 STOMP 1.2 over WebSocket |
| 时区 | 服务端统一按 UTC 保存时间，响应使用 ISO-8601 |

本设计以 `docs/PRD.md`、`docs/plan.md` 和 `docs/database.md` 为准。接口最终实现必须同步生成 OpenAPI 文档，并在对应业务单元开发前冻结请求、响应、状态机、权限和错误码。

## 2. 通用约定

### 2.1 请求与响应

- JSON 字段使用 `camelCase`；枚举使用稳定的大写字符串，不使用 Java ordinal。
- 数据库 `BIGINT` 业务 ID 在 JSON 中统一序列化为十进制字符串，避免 JavaScript 精度丢失；客户端不得自行拼接带业务含义的 ID。
- 除健康检查、OpenAPI、文件流和 `204 No Content` 外，所有 JSON 接口使用统一响应结构。
- 普通成功返回 `200`，创建返回 `201`，异步接受返回 `202`，删除成功返回 `204`。
- 请求头：`Content-Type: application/json`、`Accept: application/json`。
- 服务端在响应头 `X-Trace-Id` 和响应体中返回链路 ID。
- 写操作的幂等场景必须携带 `Idempotency-Key`；消息发送使用请求体中的 `clientMessageId`。

统一响应：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {},
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "timestamp": "2026-07-21T08:00:00Z"
}
```

分页数据：

```json
{
  "items": [],
  "page": 1,
  "size": 20,
  "totalElements": 0,
  "totalPages": 0
}
```

页码分页默认 `page=1,size=20`，`size` 最大为 100。动态流和消息历史优先使用游标：`cursor`、`limit`，`limit` 最大为 100。排序字段必须由服务端白名单映射。

### 2.2 核心数据模型

以下模型是各接口 `data` 中的最小公共字段；业务模块可以增加字段，但不得返回被权限规则禁止的敏感字段。

| 模型 | 字段 |
|---|---|
| `UserSummary` | `userId`、`displayName`、`avatarFileId`、`roles`、`status` |
| `PostSummary` | `postId`、`author`、`content`、`imageFileIds`、`topics`、`emotionTags`、`visibility`、`moderationStatus`、`likeCount`、`commentCount`、`createdAt` |
| `Application` | `applicationId`、`applicantId`、`type`、`status`、`reviewNote`、`createdAt`、`updatedAt` |
| `AppointmentSummary` | `appointmentId`、`counselorId`、`clientId`、`slotId`、`status`、`startAt`、`endAt` |
| `Notification` | `notificationId`、`type`、`title`、`summary`、`resourceType`、`resourceId?`、`targetRef?`、`readAt`、`createdAt` |

错误响应示例：

```json
{
  "code": "MODERATION-409-001",
  "message": "该审核项已被处理",
  "data": null,
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "timestamp": "2026-07-21T08:00:00Z"
}
```

### 2.3 认证与权限

需要登录的 HTTP 请求使用：

```http
Authorization: Bearer <access-jwt>
```

Access Token 默认 15 分钟，仅保存在前端内存。Refresh Token 默认 7 天，仅通过 `HttpOnly; SameSite=Lax` Cookie 传输；刷新时必须轮换，重用旧令牌会撤销整个令牌族。退出、封禁、强制改密和管理员重置密码会撤销用户全部会话。

角色：`USER`、`VOLUNTEER`、`COUNSELOR`、`ADMIN`、`SUPER_ADMIN`。接口必须同时检查角色权限、资源所有权和业务状态，前端隐藏按钮不能代替后端授权。

### 2.4 错误码

错误响应的 `data` 固定为 `null`，不暴露堆栈、SQL、文件绝对路径、令牌、密钥或消息正文。

| HTTP | 错误码 | 含义 |
|---:|---|---|
| 400 | `COMMON-400-001` | 参数格式、字段校验或业务输入错误 |
| 401 | `AUTH-401-001` | 未登录、令牌过期或令牌无效 |
| 403 | `AUTH-403-001` | 无角色权限、资源越权或访问被封禁 |
| 404 | `COMMON-404-001` | 资源不存在或对当前用户不可见 |
| 409 | `COMMON-409-001` | 无明确领域归属的通用幂等或状态冲突 |
| 409 | `MODERATION-409-001` | 举报、审核或危机事件状态冲突 |
| 409 | `COUNSELING-409-001` | 时间槽已被占用或预约状态冲突 |
| 413 | `FILE-413-001` | 文件大小超过业务限制 |
| 415 | `FILE-415-001` | 文件类型不支持 |
| 429 | `COMMON-429-001` | 请求超过限流策略 |
| 500 | `COMMON-500-001` | 未知服务错误 |

## 3. 接口目录

### 3.1 认证与用户

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `POST` | `/auth/register` | 公开 | 邮箱密码注册，返回用户摘要 |
| `POST` | `/auth/login` | 公开 | 登录，返回 Access Token；写入 Refresh Cookie |
| `POST` | `/auth/refresh` | Refresh Cookie | 校验 Origin 并轮换令牌 |
| `POST` | `/auth/logout` | 登录用户 | 撤销当前会话；返回 `204` |
| `POST` | `/auth/reauthenticate` | 登录用户 | 校验当前密码并签发 5 分钟有效的高风险操作凭证 |
| `GET` | `/users/me` | 本人 | 获取个人资料、角色和账号状态 |
| `PATCH` | `/users/me` | 本人 | 修改昵称、头像、简介等资料 |
| `POST` | `/users/me/password` | 本人 | 修改密码；临时密码用户必须先调用 |
| `GET` | `/users/me/volunteer-application` | 本人 | 查看志愿者申请状态 |
| `POST` | `/users/me/volunteer-application` | 本人 | 提交或补充志愿者申请 |

登录请求示例：

```json
{
  "email": "user@example.com",
  "password": "password"
}
```

登录响应 `data`：`accessToken`、`expiresIn`、`user`、`mustChangePassword`。密码永不进入日志、审计或事件载荷。

### 3.2 社区与互动

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/posts?cursor=&limit=&topic=&emotion=` | 登录用户 | 浏览公开帖子；匿名帖不返回真实用户字段 |
| `POST` | `/posts` | 登录用户 | 创建普通或匿名帖子，命中规则时进入审核 |
| `GET` | `/posts/{postId}` | 登录用户 | 获取帖子详情、评论摘要和互动状态 |
| `DELETE` | `/posts/{postId}` | 作者/管理员 | 软删除帖子，返回 `204` |
| `GET` | `/posts/{postId}/comments?cursor=&limit=` | 登录用户 | 一级评论列表 |
| `POST` | `/posts/{postId}/comments` | 登录用户 | 创建评论 |
| `DELETE` | `/comments/{commentId}` | 作者/管理员 | 软删除评论 |
| `PUT` | `/posts/{postId}/like` | 登录用户 | 点赞，重复调用幂等 |
| `DELETE` | `/posts/{postId}/like` | 登录用户 | 取消点赞 |
| `PUT` | `/posts/{postId}/favorite` | 登录用户 | 收藏 |
| `DELETE` | `/posts/{postId}/favorite` | 登录用户 | 取消收藏 |
| `PUT` | `/users/{userId}/follow` | 登录用户 | 关注用户 |
| `DELETE` | `/users/{userId}/follow` | 登录用户 | 取消关注 |
| `GET` | `/topics?keyword=&page=&size=` | 登录用户 | 规范化话题搜索 |
| `POST` | `/files/images` | 登录用户 | 上传图片，最多 9 张、单张不超过 10 MB |

创建帖子请求：

```json
{
  "content": "今天有点难受，想找人聊聊。",
  "anonymous": true,
  "emotionTags": ["LOW_MOOD"],
  "topics": ["情绪记录"],
    "imageFileIds": ["3001"]
}
```

`emotionTags` 最多包含 3 个由用户手动选择的标签。帖子持久化状态拆分为 `visibility=PUBLIC/ISOLATED/DELETED` 和 `moderationStatus=PASSED/PENDING/REJECTED/CRISIS`：正常内容为 `PUBLIC+PASSED`，待审核或危机内容为 `ISOLATED+PENDING/CRISIS`。匿名帖的作者在所有普通接口中统一返回 `null` 或会话别名，禁止通过详情、评论、通知、搜索和事件反推出真实身份。

### 3.3 举报、审核与危机处置

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `POST` | `/reports` | 登录用户 | 举报帖子、评论、用户或消息 |
| `GET` | `/moderation/queue?type=&status=&page=&size=` | 志愿者/管理员 | 获取本人有权限处理的审核队列 |
| `GET` | `/moderation/items/{itemId}` | 志愿者/管理员 | 获取最小审核上下文 |
| `POST` | `/moderation/items/{itemId}/actions` | 志愿者/管理员 | 通过、拒绝、删除、标记危机 |
| `POST` | `/moderation/users/{userId}/mute` | 志愿者/管理员 | 志愿者仅可设置 1/12/24 小时禁言 |
| `POST` | `/moderation/users/{userId}/ban` | 管理员 | 封禁用户并撤销全部会话 |
| `GET` | `/crisis-events?status=&page=&size=` | 志愿者/咨询师/管理员 | 查看权限范围内危机事件 |
| `POST` | `/crisis-events/{eventId}/notes` | 志愿者/咨询师/管理员 | 补充处置说明或升级 |
| `POST` | `/identity-unlock/requests` | 管理员 | 申请解锁匿名身份，必须填写事由 |
| `GET` | `/identity-unlock/requests/{requestId}` | 申请人/超管 | 查询申请状态 |
| `POST` | `/identity-unlock/requests/{requestId}/approve` | 超级管理员 | 审批一次性查看权限 |
| `POST` | `/identity-unlock/requests/{requestId}/view` | 获授权管理员 | 一次性查看；成功或失败都审计 |

匿名解锁返回最小必要身份信息，不返回完整资料、密码、令牌或无关内容。审批、授权和查看必须分别审计，审计不可用时高风险操作失败关闭。

### 3.4 普通私信与匿名聊天

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/conversations?type=&page=&size=` | 会话参与者 | 会话列表和未读数 |
| `POST` | `/conversations/requests` | 登录用户 | 发起普通私信请求 |
| `POST` | `/conversations/requests/{requestId}/accept` | 接收方 | 接受后建立会话 |
| `POST` | `/conversations/requests/{requestId}/reject` | 接收方 | 拒绝请求 |
| `POST` | `/conversations/requests/{requestId}/cancel` | 发起方 | 取消仍为 `PENDING` 的请求 |
| `GET` | `/conversations/{conversationId}/messages?cursor=&limit=` | 会话参与者 | 历史消息；正文按参与者权限读取 |
| `POST` | `/conversations/{conversationId}/read` | 会话参与者 | 标记已读 |
| `POST` | `/anonymous-greetings` | 登录用户 | 从帖子发起匿名问候 |
| `GET` | `/anonymous-greetings?status=` | 登录用户 | 查看收到/发出的问候 |
| `POST` | `/anonymous-greetings/{greetingId}/accept` | 接收方 | 接受并创建匿名会话 |
| `POST` | `/anonymous-conversations/{conversationId}/exit` | 会话参与者 | 退出匿名会话 |
| `PUT` | `/users/{userId}/block` | 登录用户 | 屏蔽用户并断开相关能力 |
| `DELETE` | `/users/{userId}/block` | 登录用户 | 解除屏蔽 |
| `POST` | `/messages/{messageId}/report` | 登录用户 | 举报单条消息 |

消息不通过普通 REST 创建，统一使用 STOMP `SEND`，以 UUID `clientMessageId` 实现幂等。普通私信第一版依赖参与者鉴权，不承诺端到端加密；匿名会话只返回别名和会话 ID，不返回双方账号 ID。匿名问候或会话结束 30 天后清理密文、查询令牌、身份映射和包裹数据密钥，仅保留非识别性最小审计元数据。

### 3.5 咨询师、排班与预约

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/counselors/applications/me` | 本人 | 查询当前咨询师认证申请和补充材料要求 |
| `POST` | `/counselors/applications` | 已登录用户 | 首次提交或在 `NEEDS_INFO`/资料变更后重新提交真实姓名、简介、领域和资质文件 ID |
| `GET` | `/counselors?specialty=&page=&size=` | 公开/登录用户 | 查看已认证咨询师列表 |
| `GET` | `/counselors/{counselorId}` | 公开/登录用户 | 查看主页和匿名评价 |
| `PATCH` | `/counselors/me/profile` | 已认证咨询师 | 修改简介和擅长领域 |
| `POST` | `/schedules/rules` | 已认证咨询师 | 创建每周重复排班规则 |
| `PATCH` | `/schedules/rules/{ruleId}` | 所有者 | 修改未生效规则 |
| `POST` | `/schedules/overrides` | 已认证咨询师 | 调整指定日期时间槽 |
| `GET` | `/counselors/{counselorId}/slots?from=&to=` | 公开/登录用户 | 查询具体日期可预约时间槽 |
| `POST` | `/appointments` | 登录用户 | 提交预约，需 `Idempotency-Key` |
| `GET` | `/appointments?page=&size=&status=` | 预约双方 | 查询自己的预约 |
| `GET` | `/appointments/{appointmentId}` | 预约双方 | 查询预约详情 |
| `POST` | `/appointments/{appointmentId}/accept` | 咨询师 | 接受 `PENDING` 预约 |
| `POST` | `/appointments/{appointmentId}/reject` | 咨询师 | 拒绝 `PENDING` 预约 |
| `POST` | `/appointments/{appointmentId}/cancel` | 用户/咨询师 | 按规则取消 |
| `POST` | `/appointments/{appointmentId}/start` | 预约双方 | 到开始时间后开始咨询 |
| `POST` | `/appointments/{appointmentId}/complete` | 预约双方 | 结束咨询并生成记录 |
| `GET` | `/appointments/{appointmentId}/record` | 预约双方 | 查看咨询记录正文 |
| `POST` | `/appointments/{appointmentId}/review` | 用户 | 完成后一次性评价 |
| `POST` | `/reviews/{reviewId}/reply` | 对应咨询师 | 一次性回复评价 |

预约请求：

```json
{
  "counselorId": "1001",
  "slotId": "2001",
  "clientNote": "希望进行文字交流"
}
```

预约状态为 `PENDING`、`ACCEPTED`、`REJECTED`、`CANCELLED`、`IN_PROGRESS`、`COMPLETED`；时间槽持久化状态为 `AVAILABLE`、`LOCKED`、`COMPLETED`、`CLOSED`。`CLOSED` 是内部状态，公开槽位接口不将其返回为可选项。创建预约时必须在事务中锁定时间槽并再次检查状态，冲突返回 `COUNSELING-409-001`。用户仅可在开始前 24 小时之外主动取消。管理员只能查看预约元数据，不能读取咨询记录正文。

### 3.6 通知

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/notifications?cursor=&limit=&unreadOnly=` | 本人 | 通知列表，断线后补拉 |
| `GET` | `/notifications/unread-count` | 本人 | 获取未读总数 |
| `POST` | `/notifications/{notificationId}/read` | 本人 | 标记单条已读 |
| `POST` | `/notifications/read-all` | 本人 | 全部标记已读 |
| `GET` | `/notifications/{notificationId}/target` | 本人 | 鉴权后解析普通资源或匿名不透明目标，返回最小路由信息 |

普通资源通知返回 `resourceId` 且 `targetRef=null`；匿名资源通知返回随机 `targetRef` 且 `resourceId=null`；系统通知允许两者均为空。通知不携带私信、匿名消息、咨询记录和资质材料正文，客户端不得自行解析 `targetRef`。

### 3.7 管理后台

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/admin/dashboard` | 管理员/超管 | 待审核、举报、危机和预约统计 |
| `GET` | `/admin/users?page=&size=&status=&role=` | 管理员/超管 | 用户列表与元数据 |
| `POST` | `/admin/users/{userId}/temporary-password` | 管理员 | 填写原因并生成一次性临时密码，仅展示一次 |
| `POST` | `/admin/users` | 超级管理员 + 重新认证 | 创建管理员账号并一次性返回临时密码 |
| `PUT` | `/admin/users/{userId}/roles/{roleCode}` | 超级管理员 + 重新认证 | 向既有账号授予管理员角色 |
| `DELETE` | `/admin/users/{userId}/roles/{roleCode}` | 超级管理员 + 重新认证 | 撤销管理员角色，不影响其他组合角色 |
| `POST` | `/admin/users/{userId}/disable` | 超级管理员 + 重新认证 | 禁用管理员并撤销令牌与在线连接 |
| `POST` | `/admin/users/{userId}/enable` | 超级管理员 + 重新认证 | 恢复已禁用管理员账号 |
| `GET` | `/admin/volunteer-applications?page=&size=&status=` | 管理员/超管 | 志愿者申请审核队列 |
| `POST` | `/admin/volunteer-applications/{applicationId}/actions` | 管理员/超管 | 通过、驳回或要求补充材料 |
| `GET` | `/admin/counselor-applications?page=&size=&status=` | 管理员/超管 | 咨询师认证审核队列 |
| `POST` | `/admin/counselor-applications/{applicationId}/actions` | 管理员/超管 | 通过、驳回或要求补充材料 |
| `GET` | `/admin/reports/{reportId}` | 志愿者/管理员/超管 | 查看举报所需的最小上下文 |
| `POST` | `/admin/reports/{reportId}/actions` | 志愿者/管理员/超管 | 处理、忽略或升级举报 |
| `GET` | `/admin/audit-logs?page=&size=&actorId=&resourceType=` | 管理员/超管 | 查询不可变审计日志 |
| `GET` | `/admin/identity-unlock/requests` | 超级管理员 | 高风险身份解锁审批队列 |

管理员接口默认只返回元数据和脱敏摘要，不提供完整咨询正文、匿名消息正文、密码、令牌或资质文件下载。

标记“重新认证”的接口必须携带 `X-Reauth-Token`。该凭证由 `/auth/reauthenticate` 签发，仅绑定当前用户、目标操作类别和 5 分钟有效期，不得作为普通 Access Token 使用；每次高风险操作仍需填写原因并写审计。

审核动作请求：

```json
{
  "action": "APPROVE",
  "reason": "材料完整，审核通过"
}
```

`action` 按资源限制为：申请使用 `APPROVE`、`REJECT`、`REQUEST_MORE_INFO`；举报使用 `RESOLVE`、`DISMISS`、`ESCALATE`。每次审核必须记录原因；重复处理同一终态资源返回 `MODERATION-409-001`，不能静默覆盖之前的审核结论。

## 4. WebSocket / STOMP

### 4.1 连接

- WebSocket 地址：`/api/ws`。
- `CONNECT` Header 携带 `Authorization: Bearer <access-jwt>` 和客户端版本。
- 握手和每条入站消息都执行身份、角色、会话参与者和资源状态校验。
- Nginx 校验 Origin 并转发 WebSocket；服务端不允许通过订阅地址绕过授权。

### 4.2 目的地

| 目的地 | 用途 | 访问者 |
|---|---|---|
| `/user/queue/messages` | 普通私信推送 | 对应会话参与者 |
| `/user/queue/notifications` | 通知推送 | 当前用户 |
| `/user/queue/appointments` | 预约状态推送 | 预约双方 |
| `/user/queue/consultations` | 咨询会话推送 | 预约双方 |
| `/app/conversations/{conversationId}/messages` | 发送普通私信 | 会话参与者 |
| `/app/anonymous/{conversationId}/messages` | 发送匿名消息 | 匿名会话参与者 |
| `/app/consultations/{appointmentId}/messages` | 发送咨询消息 | 当前预约双方 |

消息发送示例：

```json
{
  "clientMessageId": "018f842d-db7a-75b2-ba76-ea97d3122b69",
  "content": "你好，最近还好吗？"
}
```

服务端返回的消息事件包含 `messageId`、`clientMessageId`、`conversationId`、`senderAlias`、`createdAt` 和 `traceId`。不包含匿名用户真实 ID、加密密钥或原始密文。重复 `clientMessageId` 返回第一次成功结果，不重复创建消息。

## 5. 状态与幂等规则

| 资源 | 允许的关键迁移 |
|---|---|
| 帖子 | `ISOLATED+PENDING/CRISIS -> PUBLIC+PASSED / ISOLATED+REJECTED`；任何业务删除进入 `DELETED` |
| 举报 | `PENDING -> PROCESSING -> RESOLVED/DISMISSED`；危机升级创建或更新独立 `crisis_event` |
| 志愿者/咨询师申请 | `PENDING -> NEEDS_INFO/APPROVED/REJECTED`；补充后 `NEEDS_INFO -> PENDING` |
| 危机事件 | `OPEN -> ASSESSING -> ESCALATED/RESOLVED -> CLOSED` |
| 私信请求 | `PENDING -> ACCEPTED/REJECTED/CANCELLED`；接受后才创建或激活会话 |
| 预约 | `PENDING -> ACCEPTED/REJECTED/CANCELLED`；`ACCEPTED -> IN_PROGRESS/CANCELLED`；`IN_PROGRESS -> COMPLETED` |
| 匿名问候 | `PENDING -> ACCEPTED/REJECTED/EXPIRED` |
| 时间槽 | `AVAILABLE -> LOCKED/COMPLETED/CLOSED`；`CLOSED` 仅为内部状态，不进入公开可选槽位 |

禁止从终态回退。重复提交相同幂等键必须返回相同业务结果；相同资源的不同业务操作不能用幂等键掩盖状态冲突。数据库唯一约束和事务状态校验是最终一致性边界，唯一键异常必须转换成稳定业务错误。

## 6. 文件接口

图片接口使用 `multipart/form-data`，服务端校验扩展名、MIME、文件头和大小，文件名由服务端生成 UUID。文件元数据接口只返回 `fileId`、`purpose`、`mimeType`、`size` 和上传状态；业务接口使用受控的短期下载地址或流式响应，不暴露本地绝对路径。

第一版图片限制为 jpg/png/webp、单张 10 MB、帖子最多 9 张。资质材料只允许审核授权人员访问，正文不进入日志、通知和事件载荷。

## 7. 审计与事件

高风险操作至少审计：TraceId、SpanId、操作者、角色、动作、资源类型、资源 ID、结果、错误码和耗时。审计记录不可更新或删除。跨模块通知通过 Transactional Outbox 发布，事件信封包含 `eventId`、`eventKey`、`eventType`、`occurredAt`、`aggregateType`、`aggregateId`、`recipientId`、`traceparent`、`schemaVersion`。`eventKey` 由生产者根据业务动作稳定生成，用于防止同一事务重复创建事件；消费者使用 `eventId` 幂等消费。

事件载荷不得包含密码、令牌、私信正文、匿名消息正文、咨询正文或资质文件正文。事件消费者必须按 `eventId` 幂等。

匿名帖子和评论的创建审计不返回或持久化明文操作者 ID，真实关联只保存在受保护的匿名身份表。匿名资源事件和通知使用随机不透明目标引用，禁止将真实 `recipientId/actorId` 与可回连匿名资源的业务 ID 同时持久化；跳转目标由后端在鉴权后解析。

## 8. v1 不提供

第一版不提供支付、退款、语音/视频咨询、医疗诊断、紧急救援承诺、短信/邮件找回密码、DeepSeek 或其他 AI 调用。上述能力如需加入，必须新增版本或 ADR，并补充权限、隐私、限流和审计设计。

## 9. 联调与验收清单

- 未登录、无权限、资源越权、状态冲突和限流均返回稳定错误码及 `traceId`。
- 匿名帖子、评论、通知、搜索和消息接口不泄露真实身份。
- 未完成超级管理员审批时，匿名身份解锁接口拒绝访问。
- 同一咨询师同一时间槽并发预约仅允许一个成功。
- 非预约参与者不能读取咨询记录或订阅咨询 STOMP 目的地。
- 用户只能提交一次评价，咨询师只能回复一次。
- 封禁、重置密码和强制改密后旧令牌立即失效。
- 图片类型、大小、数量和下载权限校验有效。
- 所有业务写操作可通过 TraceId 关联操作审计；消息正文和敏感材料不进入普通日志。

## 10. 修改记录

| 日期 | 版本 | 修改内容 |
|---|---|---|
| 2026-07-21 | v1.1-draft | 建立第一版 REST/STOMP 接口草案 |
| 2026-07-21 | v1.2-development | 统一 ID、TraceId、UUID 和错误码，补充匿名通知目标、内部槽位状态、私信读取策略、管理员生命周期与重新认证接口 |

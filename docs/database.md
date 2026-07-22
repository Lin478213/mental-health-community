# 心岛数据库设计

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 产品 | 心岛心理健康互助社区 |
| 数据库 | MySQL 8.x，InnoDB，`utf8mb4_0900_ai_ci` |
| 文档版本 | v1.2-development |
| 设计范围 | PRD v1.2 第一版 Must Have |
| 关联文档 | `docs/PRD.md`、`docs/plan.md`、`docs/apidesign.md`、`docs/adr/0001-technical-baseline.md` |

本文是逻辑设计和迁移实现基线。实际建表由各业务模块的 Flyway 脚本分批交付；已经执行过的迁移不得修改。

## 2. 设计原则

1. 使用模块化单体和单一 MySQL 实例，每张业务表只有一个模块负责写入；跨模块通过应用接口或 Outbox 事件协作。
2. 业务主键统一使用 `BIGINT`，由应用侧生成分布式 ID；Outbox 事件使用 UUID `CHAR(36)`。
3. 所有时间点以 UTC 写入 `TIMESTAMP(6)`；排班另存 `Asia/Shanghai` 下的本地日期和时间，避免时区换算破坏槽位唯一性。
4. 枚举以稳定大写字符串入库，禁止保存 Java ordinal。金额不在第一版范围内。
5. 帖子、评论等用户内容使用软删除；点赞、收藏、关注等可重建关系使用物理删除，避免软删除唯一键失效。
6. 密码只保存 BCrypt 哈希。匿名身份、匿名聊天正文、咨询正文和资质材料采用 AES-256-GCM 信封加密，主密钥不进入数据库。
7. 外键用于模块内部的强关系；多态资源引用和跨模块引用由索引、应用校验与集成测试保证，避免形成跨模块迁移耦合。
8. 数据库约束是并发一致性的最后防线。预约、幂等消息、评价和互动关系不能只依赖前端或 Redis。
9. 匿名资源不得通过聊天、通知、Outbox 或审计表形成新的 `resource_id -> user_id` 明文旁路；需要投递或跳转时使用随机不透明引用和受保护的加密映射。

## 3. 通用字段与命名

### 3.1 命名规范

- 表名、列名和索引名使用 `snake_case`，表名使用单数形式。
- 主键命名为 `id`；外键命名为 `<实体>_id`。
- 唯一索引使用 `uk_<表>_<字段>`，普通索引使用 `idx_<表>_<字段>`。
- 布尔列使用 `TINYINT(1)`，名称使用 `is_`、`has_` 或明确状态名。
- JSON 只用于角色快照、规则配置、事件载荷等结构易扩展且不承担核心关联查询的数据。
- 文中列出的状态字段在迁移中必须建立 `CHECK` 约束；应用枚举、数据库值和 API 契约使用同一稳定代码。

### 3.2 可审计实体字段

除文中明确标记为“关系表”或“不可变表”的表外，核心业务表默认包含：

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `BIGINT` | PK | 应用生成的业务 ID |
| `created_by` | `BIGINT` | NULL | 创建者；系统任务可为空 |
| `updated_by` | `BIGINT` | NULL | 最近更新者 |
| `created_at` | `TIMESTAMP(6)` | NOT NULL | UTC 创建时间 |
| `updated_at` | `TIMESTAMP(6)` | NOT NULL | UTC 更新时间 |
| `created_trace_id` | `CHAR(32)` | NOT NULL | 创建链路 TraceId |
| `updated_trace_id` | `CHAR(32)` | NOT NULL | 最近更新链路 TraceId |
| `deleted` | `TINYINT(1)` | NOT NULL DEFAULT 0 | 逻辑删除标记 |
| `version` | `BIGINT` | NOT NULL DEFAULT 0 | 乐观锁版本 |

关系表至少包含 `created_at`；需要操作追踪时增加 `created_by`。不可变审计、消息和事件表使用各自定义，不强制套用乐观锁或软删除字段。

### 3.3 状态代码基线

| 聚合 | 数据库状态 |
|---|---|
| 志愿者申请、咨询师认证 | `PENDING`、`NEEDS_INFO`、`APPROVED`、`REJECTED` |
| 内容可见性 | `PUBLIC`、`ISOLATED`、`DELETED` |
| 内容审核 | `PASSED`、`PENDING`、`REJECTED`、`CRISIS` |
| 举报 | `PENDING`、`PROCESSING`、`RESOLVED`、`DISMISSED` |
| 危机事件 | `OPEN`、`ASSESSING`、`ESCALATED`、`RESOLVED`、`CLOSED` |
| 私信请求 | `PENDING`、`ACCEPTED`、`REJECTED`、`CANCELLED` |
| 普通私信会话 | `ACTIVE`、`CLOSED` |
| 匿名问候 | `PENDING`、`ACCEPTED`、`REJECTED`、`EXPIRED` |
| 匿名会话 | `ACTIVE`、`ENDED` |
| 预约 | `PENDING`、`ACCEPTED`、`REJECTED`、`CANCELLED`、`IN_PROGRESS`、`COMPLETED` |

内容同时使用可见性和审核状态：正常发布为 `PUBLIC + PASSED`，命中普通规则为 `ISOLATED + PENDING`，命中危机规则为 `ISOLATED + CRISIS`。危机升级通过 `crisis_event` 表达，不向 `report.status` 增加另一套 `ESCALATED` 语义。

## 4. 总体关系

```mermaid
erDiagram
    app_user ||--o{ user_role : owns
    role ||--o{ user_role : grants
    app_user ||--o{ post : publishes
    post ||--o{ comment : contains
    post ||--o{ post_topic : tagged
    topic ||--o{ post_topic : classifies
    post ||--o{ post_like : receives
    app_user ||--o{ post_like : performs
    app_user ||--o{ report : submits
    report ||--o{ moderation_action : resolved_by
    app_user ||--o{ direct_message_request : requests
    app_user ||--o{ direct_conversation_participant : joins
    direct_conversation ||--o{ direct_message : contains
    anonymous_conversation ||--o{ anonymous_message : contains
    counselor_profile ||--o{ counselor_slot : provides
    counselor_slot ||--o{ appointment : requested_for
    appointment ||--o| consultation_session : starts
    consultation_session ||--o{ consultation_message : contains
    appointment ||--o| consultation_review : receives
    app_user ||--o{ notification : receives
```

为保护匿名身份，匿名帖子与用户的真实关联不直接出现在 `post.author_id`，而由独立加密关联表维护。

## 5. 用户与权限模块

### 5.1 `app_user`

保存账号、安全状态和公开资料，不保存咨询师真实资料。

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `email` | `VARCHAR(254)` | 规范化小写邮箱 |
| `password_hash` | `VARCHAR(100)` | BCrypt 哈希 |
| `nickname` | `VARCHAR(50)` | 社区昵称 |
| `avatar_file_id` | `BIGINT NULL` | 头像文件 |
| `bio` | `VARCHAR(500) NULL` | 个人简介 |
| `status` | `VARCHAR(20)` | `ACTIVE`、`BANNED`、`DISABLED` |
| `token_version` | `BIGINT` | 封禁、改密和强制退出时递增 |
| `must_change_password` | `TINYINT(1)` | 是否必须修改临时密码 |
| `last_login_at` | `TIMESTAMP(6) NULL` | 最近登录时间 |

约束与索引：`UNIQUE(email)`；`INDEX(status, created_at)`；邮箱在应用层规范化后写入。公开接口不得返回邮箱、密码哈希或令牌版本。

### 5.2 权限表

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `role` | `code VARCHAR(40)`, `name VARCHAR(60)`, `is_system` | `UNIQUE(code)`；内置 `USER`、`VOLUNTEER`、`COUNSELOR`、`ADMIN`、`SUPER_ADMIN` |
| `permission` | `code VARCHAR(80)`, `name VARCHAR(80)` | `UNIQUE(code)`；表达细粒度能力 |
| `role_permission` | `role_id`, `permission_id`, `created_at` | PK `(role_id, permission_id)` |
| `user_role` | `id`, `user_id`, `role_id`, `active_role_id GENERATED`, `granted_by`, `granted_at`, `revoked_by`, `revoked_at` | 一个用户可组合多个角色；`UNIQUE(user_id, active_role_id)` 保证同一角色只有一个活跃授权 |

`role_permission` 使用复合主键；`user_role` 需要保留撤销和重新授予历史，因此使用代理主键。`active_role_id` 在 `revoked_at IS NULL` 时等于 `role_id`，否则为 NULL，利用 MySQL 唯一键允许多个 NULL 的规则保留历史。超级管理员不能通过普通角色申请流程获得。

### 5.3 会话与账号安全

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `refresh_session` | `user_id`, `token_hash CHAR(64)`, `family_id CHAR(36)`, `expires_at`, `revoked_at`, `replaced_by_id`, `ip_hash`, `user_agent_hash` | `UNIQUE(token_hash)`；只保存刷新令牌摘要，支持轮换和重用检测 |
| `temporary_password_reset` | `user_id`, `password_version`, `reset_by`, `reason`, `used_at`, `expires_at` | 只记录重置事件，不记录临时密码正文 |

### 5.4 `volunteer_application`

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `applicant_id` | `BIGINT` | 申请用户 |
| `statement` | `TEXT` | 申请说明 |
| `status` | `VARCHAR(20)` | `PENDING`、`APPROVED`、`REJECTED`、`NEEDS_INFO` |
| `reviewer_id` | `BIGINT NULL` | 审核人 |
| `review_note` | `VARCHAR(1000) NULL` | 审核说明 |
| `reviewed_at` | `TIMESTAMP(6) NULL` | 审核时间 |
| `active_applicant_id` | `BIGINT GENERATED` | `PENDING/NEEDS_INFO` 时等于申请人 ID，否则为空 |

索引：`INDEX(status, created_at)`、`INDEX(applicant_id, created_at)`、`UNIQUE(active_applicant_id)`。数据库唯一键保证同一申请人只有一个 `PENDING/NEEDS_INFO` 申请；审核使用带当前状态的条件更新，审批通过与角色授予在同一事务完成。

## 6. 文件模块

### 6.1 `stored_file`

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `owner_id` | `BIGINT` | 文件所有者 |
| `purpose` | `VARCHAR(30)` | `AVATAR`、`POST_IMAGE`、`COUNSELOR_CREDENTIAL` |
| `storage_key` | `VARCHAR(255)` | UUID 生成的相对存储键，不保存可公开绝对路径 |
| `original_name` | `VARCHAR(255)` | 脱敏后的原始文件名 |
| `mime_type` | `VARCHAR(100)` | 服务端探测结果 |
| `size_bytes` | `BIGINT` | 文件大小 |
| `sha256` | `CHAR(64)` | 内容摘要 |
| `status` | `VARCHAR(20)` | `PENDING`、`ACTIVE`、`QUARANTINED`、`DELETED` |
| `is_encrypted` | `BOOLEAN` | 是否加密存储 |
| `key_version` | `VARCHAR(32) NULL` | 主密钥版本；加密文件内容以 C-07 packed envelope 落盘 |
| `content_aad` | `VARCHAR(128) NULL` | 文件内容加密 AAD 绑定摘要 |

约束与索引：`UNIQUE(storage_key)`、`INDEX(owner_id, purpose, status)`、`CHECK(size_bytes > 0)`。帖子图片最多 9 张和单张 10 MB 由应用校验，资质文件必须 `is_encrypted=1`。

## 6A. 调度与清理模块

### 6A.1 `scheduled_task_run`

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `run_id` | `VARCHAR(36)` | 任务实例 ID |
| `task_id` | `VARCHAR(120)` | 稳定任务名，如 `outbox.dispatch` |
| `trigger_type` | `VARCHAR(32)` | `SCHEDULED`、`MANUAL`、`TEST` |
| `status` | `VARCHAR(24)` | `RUNNING`、`SUCCESS`、`FAILED`、`SKIPPED_LOCKED` |
| `attempts` | `INT` | 已执行尝试次数 |
| `max_attempts` | `INT` | 本次运行允许的最大尝试次数 |
| `processed_count` | `INT` | 本次运行处理的记录数量 |
| `lock_key`、`lock_owner` | `VARCHAR` | 互斥锁键和 owner token |
| `trace_id` | `CHAR(32) NULL` | 任务实例 TraceId |
| `last_error_code` | `VARCHAR(64) NULL` | 稳定错误码 |
| `last_error_message` | `VARCHAR(500) NULL` | 脱敏后的错误摘要 |
| `started_at`、`finished_at` | `TIMESTAMP(6)` | UTC 开始和结束时间 |

索引：`INDEX(task_id, started_at)`、`INDEX(status, started_at)`。该表只记录通用运行实例和故障定位信息，不保存 Outbox payload、匿名消息正文、资质材料密文或其他敏感业务载荷。

## 7. 社区模块

### 7.1 `post`

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `author_id` | `BIGINT NULL` | 公开帖子作者；匿名帖子必须为空 |
| `content` | `TEXT` | 帖子正文；已删除后可按保留策略清空 |
| `visibility` | `VARCHAR(20)` | `PUBLIC`、`ISOLATED`、`DELETED` |
| `moderation_status` | `VARCHAR(20)` | `PASSED`、`PENDING`、`REJECTED`、`CRISIS` |
| `is_anonymous` | `TINYINT(1)` | 匿名标记 |
| `published_at` | `TIMESTAMP(6) NULL` | 实际公开时间 |
| `like_count`、`comment_count`、`favorite_count` | `INT UNSIGNED` | 展示计数缓存，关系表为事实来源 |

索引：`INDEX(visibility, published_at DESC, id DESC)`、`INDEX(author_id, created_at DESC)`、`INDEX(moderation_status, created_at)`。正文搜索第一版可使用 `FULLTEXT(content)`；中文检索若部署环境不支持合适分词，降级为话题搜索，不自行承诺高质量全文检索。

### 7.2 匿名身份关联

`anonymous_identity_link` 是高敏感表，数据库运行账号只允许受控服务访问。

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | `BIGINT` | PK |
| `resource_type` | `VARCHAR(30)` | 第一版为 `POST` 或 `COMMENT` |
| `resource_id` | `BIGINT` | 匿名资源 ID |
| `owner_lookup_token` | `BINARY(32)` | 用户 ID 经专用密钥 HMAC 后的等值查询令牌 |
| `ciphertext` | `VARBINARY(512)` | 加密后的用户关联 |
| `nonce` | `BINARY(12)` | AES-GCM Nonce |
| `key_version` | `VARCHAR(32)` | 主密钥版本 |
| `created_at`、`created_trace_id` |  | 创建审计字段 |

约束：`UNIQUE(resource_type, resource_id)`；索引 `(owner_lookup_token, resource_type)`。AAD 绑定 `resource_type + resource_id + field-purpose`。查询令牌只能用于所有权判断，不能替代审批后的解密。

### 7.3 匿名资源路由

`anonymous_route_ref` 为通知、Outbox 和匿名问候提供随机不透明引用，避免这些表再次保存匿名资源与真实用户的明文关系。

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | `CHAR(36)` | 随机 UUID，作为对外或跨模块不透明引用 |
| `purpose` | `VARCHAR(30)` | `NOTIFICATION_TARGET`、`CHAT_SOURCE` 等固定用途 |
| `target_ciphertext` | `VARBINARY(512) NULL` | 加密后的资源类型和资源 ID；到期后清空 |
| `nonce` | `BINARY(12) NULL` | AES-GCM Nonce；与目标密文一同清空 |
| `key_version` | `VARCHAR(32)` | 主密钥版本 |
| `expires_at` | `TIMESTAMP(6) NULL` | 可选失效时间 |
| `purged_at` | `TIMESTAMP(6) NULL` | 目标密文清理时间 |
| `created_at`、`created_trace_id` |  | 创建审计字段 |

AAD 绑定 `route-ref-id + purpose`。该表不保存明文 `resource_id`、`user_id` 或可逆的目标摘要；解析必须由匿名资源服务完成，并在调用方已通过资源所有权校验后返回最小跳转信息。

匿名数据防旁路规则：

1. 匿名帖子或评论的创建审计中，`audit_log.actor_id` 必须为空，真实操作者只存在于 `anonymous_identity_link`；审核人员的后续处置仍记录其真实 `actor_id`。
2. 匿名资源通知使用 `notification.target_ref_id`，`resource_id` 为空；匿名作者或评论者作为通知动作主体时，`actor_id` 为空并使用会话别名或固定匿名文案。
3. 匿名资源 Outbox 事件的 `aggregate_id` 使用 `anonymous_route_ref.id` 或不含真实资源 ID 的聚合 ID；载荷不得包含真实用户 ID 或可回连到匿名资源的业务 ID。
4. 匿名聊天请求和参与者使用 HMAC 查询令牌与加密身份，不保存 `source_post_id + recipient_id`、`conversation_id + user_id` 这类明文组合。

### 7.4 评论、图片和标签

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `comment` | `post_id`, `author_id NULL`, `content`, `is_anonymous`, `moderation_status`, `visibility`, `published_at` | 仅一级评论；索引 `(post_id, visibility, created_at, id)`；匿名时 `author_id` 为空 |
| `post_image` | `post_id`, `file_id`, `sort_order`, `created_at` | PK `(post_id, file_id)`，`UNIQUE(post_id, sort_order)`，`CHECK(sort_order BETWEEN 0 AND 8)` |
| `topic` | `normalized_name VARCHAR(80)`, `display_name VARCHAR(80)`, `usage_count` | `UNIQUE(normalized_name)`；去首尾空格并小写后去重 |
| `post_topic` | `post_id`, `topic_id`, `created_at` | PK `(post_id, topic_id)`；索引 `(topic_id, post_id)` |
| `emotion` | `code VARCHAR(30)`, `name VARCHAR(50)`, `enabled` | `UNIQUE(code)`；仅表示用户手动选择的情绪标签 |
| `post_emotion` | `post_id`, `emotion_id`, `sort_order`, `created_at` | PK `(post_id, emotion_id)`；支持 API 的 `emotionTags` 数组 |

第一版每篇帖子最多选择 3 个情绪标签，数量由应用校验；数据库关系表保存多选事实。情绪标签不得被解释为 AI 识别或医学诊断。

### 7.5 社区互动关系

| 表 | 主键/唯一键 | 说明 |
|---|---|---|
| `post_like` | PK `(post_id, user_id)` | 点赞 |
| `post_favorite` | PK `(post_id, user_id)` | 收藏 |
| `user_follow` | PK `(follower_id, followed_id)` | 关注；`CHECK(follower_id <> followed_id)` |

三张表使用物理删除，并保存 `created_at`。新增/删除关系与计数更新在同一事务完成；定时任务可依据关系表校准计数。

## 8. 审核、举报与危机模块

### 8.1 规则检测

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `detection_rule` | `rule_type`, `pattern`, `risk_level`, `action`, `enabled`, `priority` | 敏感词和危机关键词；索引 `(enabled, rule_type, priority)` |
| `detection_hit` | `rule_id`, `resource_type`, `resource_id`, `matched_fragment_hash`, `risk_level`, `created_at`, `trace_id` | 不保存不必要的完整敏感正文；索引 `(resource_type, resource_id)` |
| `moderation_case` | `resource_type`, `resource_id`, `source`, `risk_level`, `status`, `assigned_to`, `resolved_at` | 审核队列；`source` 为规则、举报或人工升级 |
| `moderation_action` | `case_id`, `actor_id`, `action`, `reason`, `result`, `created_at`, `trace_id` | 不可变处置记录，不允许更新和删除 |
| `user_sanction` | `user_id`, `type`, `starts_at`, `ends_at`, `reason`, `status`, `issued_by`, `revoked_by`, `revoked_at` | moderation 唯一写入；`type` 为 `MUTE/BAN`，索引 `(user_id, status, ends_at)` |

`moderation_case.status`：`PENDING`、`IN_REVIEW`、`RESOLVED`、`ESCALATED`、`CLOSED`。同一资源可有多个历史案件，但服务层合并重复待处理事件。

### 8.2 `report`

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `reporter_id` | `BIGINT` | 举报人 |
| `target_type` | `VARCHAR(30)` | `POST`、`COMMENT`、`USER`、`DIRECT_MESSAGE`、`ANONYMOUS_MESSAGE`、`CONSULTATION_MESSAGE` |
| `target_id` | `BIGINT` | 目标 ID |
| `reason_code` | `VARCHAR(30)` | 原因代码 |
| `description` | `VARCHAR(1000) NULL` | 补充说明 |
| `context_json` | `JSON NULL` | 经白名单裁剪的最小消息上下文 ID，不存正文副本 |
| `status` | `VARCHAR(20)` | `PENDING`、`PROCESSING`、`RESOLVED`、`DISMISSED` |
| `resolved_by`、`resolved_at`、`resolution` |  | 处理结果 |

索引：`INDEX(status, created_at)`、`INDEX(target_type, target_id)`、`INDEX(reporter_id, created_at)`。目标存在性和举报人访问权必须在写入前校验。

### 8.3 危机事件与匿名解锁

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `crisis_event` | `source_type`, `source_id`, `risk_level`, `status`, `summary`, `owner_admin_id`, `resolved_at` | 状态 `OPEN/ASSESSING/ESCALATED/RESOLVED/CLOSED`；索引 `(status, risk_level, created_at)` |
| `crisis_event_note` | `crisis_event_id`, `author_id`, `author_role`, `content`, `created_at`, `trace_id` | 不可变补充说明；索引 `(crisis_event_id, created_at, id)`，不允许更新和删除 |
| `identity_unlock_request` | `crisis_event_id`, `requester_id`, `reason`, `status`, `reviewer_id`, `review_note`, `reviewed_at`, `expires_at` | 管理员申请，超级管理员审批；状态 `PENDING/APPROVED/REJECTED/EXPIRED/CONSUMED` |
| `identity_unlock_grant` | `request_id`, `grantee_id`, `resource_type`, `resource_id`, `expires_at`, `consumed_at`, `consumed_trace_id` | `UNIQUE(request_id)`；一次性、事件范围内授权 |
| `identity_unlock_view` | `grant_id`, `viewer_id`, `resource_type`, `resource_id`, `viewed_at`, `trace_id`, `result` | 不可变查看记录，即使解密失败也留痕 |

新增危机备注时校验操作者具备该事件的查看权限；若请求同时执行升级，必须在同一事务中写入备注、条件更新 `crisis_event.status`、审计和 Outbox。身份查看事务必须先锁定 `identity_unlock_grant`，校验人员、范围、未过期且未消费，再写 `consumed_at` 和查看记录。审计写入不可用时，解密失败关闭。

## 9. 普通私信与匿名聊天模块

普通私信、匿名聊天和咨询聊天使用独立表，避免错误复用权限条件。

### 9.1 普通私信

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `direct_message_request` | `sender_id`, `recipient_id`, `pair_key BINARY(32)`, `active_pair_key GENERATED`, `greeting`, `status`, `responded_at`, `cancelled_at` | 状态 `PENDING/ACCEPTED/REJECTED/CANCELLED`；`UNIQUE(active_pair_key)` 防止同一用户对重复待处理请求 |
| `direct_conversation` | `pair_key BINARY(32)`, `status`, `last_message_id`, `last_message_at`, `next_seq` | `UNIQUE(pair_key)`；状态 `ACTIVE/CLOSED`，同一对用户复用一个历史会话 |
| `direct_conversation_participant` | `conversation_id`, `user_id`, `joined_at`, `last_read_seq`, `left_at` | PK `(conversation_id, user_id)`；每个会话恰有两名参与者，由服务校验 |
| `direct_message` | `conversation_id`, `sender_id`, `client_message_id CHAR(36)`, `seq BIGINT`, `body TEXT`, `sent_at`, `created_trace_id` | `UNIQUE(conversation_id, sender_id, client_message_id)`；`UNIQUE(conversation_id, seq)`；索引 `(conversation_id, seq DESC)` |
| `user_block` | `blocker_id`, `blocked_id`, `created_at` | messaging 唯一写入；PK `(blocker_id, blocked_id)`，阻止私信请求和会话消息 |

`pair_key` 由排序后的两个用户 ID 加固定域分隔符计算 SHA-256，保证用户顺序不影响结果；它只用于配对唯一性，不用于鉴权。`active_pair_key` 在请求状态为 `PENDING` 时等于 `pair_key`，终态时为空。

接受请求的事务先锁定 `direct_message_request`，执行状态条件更新，再创建或重新激活 `direct_conversation` 及两条参与者记录；拒绝或取消不会创建会话。接受前不能向 `direct_message` 写入消息，请求问候只保存在请求表。`last_read_seq` 表示已读水位，未读数按会话最大序号计算。

普通私信正文第一版保存在 `direct_message.body`，不声明端到端或字段级加密；读取必须校验参与者身份，正文不得进入普通日志、通知、Outbox 或审计。后续若增加静态加密，必须通过独立迁移和密钥轮换设计完成，不能只修改 API 文案。

### 9.2 匿名聊天

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `anonymous_chat_request` | `source_ref_id`, `sender_lookup_token BINARY(32) NULL`, `sender_ciphertext NULL`, `sender_nonce NULL`, `recipient_lookup_token BINARY(32) NULL`, `recipient_ciphertext NULL`, `recipient_nonce NULL`, `greeting_ciphertext NULL`, `greeting_nonce NULL`, `key_version`, `status`, `responded_at`, `purge_after`, `purged_at` | `source_ref_id` 指向不透明路由；状态 `PENDING/ACCEPTED/REJECTED/EXPIRED`；按双方查询令牌和状态建立索引 |
| `anonymous_conversation` | `request_id`, `status`, `wrapped_data_key`, `key_version`, `started_at`, `ended_at`, `purge_after`, `purged_at` | `UNIQUE(request_id)`；状态仅为 `ACTIVE/ENDED`，屏蔽会使会话结束，正文清理由 `purged_at` 表达 |
| `anonymous_participant` | `id`, `conversation_id`, `user_lookup_token BINARY(32) NULL`, `identity_ciphertext VARBINARY(512) NULL`, `nonce BINARY(12) NULL`, `key_version`, `alias`, `last_read_seq`, `left_at` | `UNIQUE(conversation_id, user_lookup_token)`、`UNIQUE(conversation_id, alias)`；不保存明文用户 ID |
| `anonymous_message` | `conversation_id`, `sender_participant_id`, `client_message_id`, `seq`, `ciphertext LONGBLOB NULL`, `nonce BINARY(12) NULL`, `sent_at`, `purged_at`, `created_trace_id` | `UNIQUE(conversation_id, sender_participant_id, client_message_id)`、`UNIQUE(conversation_id, seq)` |

匿名问候在会话建立前使用主密钥保护的独立 AES-GCM 信封，Nonce 每次随机生成，AAD 绑定 `request-id + source-ref-id + field-purpose`。发送方和接收方的查询令牌使用独立 HMAC 密钥，身份密文使用独立 Nonce；任何普通查询都不得解密身份列。

匿名消息使用会话数据密钥加密，AAD 绑定会话 ID、消息 ID、`sender_participant_id` 和序号。问候进入任一终态时设置请求 `purge_after`；会话结束时设置会话 `purge_after = ended_at + 30 days`。到期后清空请求中的问候、双方身份密文和查询令牌，清空消息 `ciphertext` 和 `nonce`、会话 `wrapped_data_key`，并清空参与者的身份密文和查询令牌。相关 `anonymous_route_ref` 在举报申诉不再需要后同步清理目标密文。消息只保留不具账号识别能力的参与者 ID、序号、时间、举报状态及审计信息，清理任务按批次和当前状态条件幂等更新。

## 10. 咨询模块

### 10.1 咨询师认证与主页

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `counselor_application` | `applicant_id`, `active_applicant_id GENERATED`, `real_name_ciphertext`, `nonce`, `key_version`, `introduction`, `status`, `reviewer_id`, `review_note`, `reviewed_at` | 真实姓名加密；`UNIQUE(active_applicant_id)`；索引 `(status, created_at)` |
| `counselor_credential` | `application_id`, `file_id`, `credential_type`, `created_at` | PK `(application_id, file_id)`；文件必须为加密资质材料 |
| `counselor_profile` | `user_id`, `display_name`, `introduction`, `verification_status`, `rating_avg DECIMAL(3,2)`, `rating_count` | `UNIQUE(user_id)`；公开主页只读取已认证资料 |
| `expertise` | `code`, `name`, `enabled` | `UNIQUE(code)` |
| `counselor_expertise` | `counselor_id`, `expertise_id`, `created_at` | PK `(counselor_id, expertise_id)` |

当真实姓名或资质变更时，新建认证申请并将公开资料标记为待复审；旧申请保留用于审计。
`active_applicant_id` 在 `PENDING/NEEDS_INFO` 时等于申请人 ID，其他状态为空，防止并发产生两个活跃认证申请。

### 10.2 排班

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `counselor_schedule_rule` | `counselor_id`, `weekday TINYINT`, `start_time TIME`, `end_time TIME`, `timezone`, `effective_from`, `effective_to`, `enabled` | 每周重复规则；`CHECK(weekday BETWEEN 1 AND 7)` |
| `counselor_schedule_override` | `counselor_id`, `slot_date DATE`, `start_time TIME`, `end_time TIME`, `action` | 单日 `ADD/CLOSE/REPLACE`；索引 `(counselor_id, slot_date)` |
| `counselor_slot` | `counselor_id`, `slot_date DATE`, `start_time TIME`, `end_time TIME`, `start_at_utc`, `end_at_utc`, `status`, `source_type`, `active_appointment_id NULL` | `UNIQUE(counselor_id, slot_date, start_time)`；索引 `(counselor_id, status, start_at_utc)` |

所有具体槽位固定为 30 分钟。`counselor_slot.status` 为 `AVAILABLE`、`LOCKED`、`COMPLETED`、`CLOSED`；`CLOSED` 用于单日关闭和历史保留。生成未来 60 天槽位时按唯一键幂等插入，单日调整优先于每周规则。

### 10.3 预约

`appointment` 的关键字段：

| 字段 | 类型 | 说明 |
|---|---|---|
| `slot_id` | `BIGINT` | 具体时间槽 |
| `user_id` | `BIGINT` | 预约用户 |
| `counselor_id` | `BIGINT` | 冗余保存，便于权限和列表查询 |
| `status` | `VARCHAR(20)` | `PENDING`、`ACCEPTED`、`REJECTED`、`CANCELLED`、`IN_PROGRESS`、`COMPLETED` |
| `request_note` | `VARCHAR(1000) NULL` | 用户预约说明，不用于诊断 |
| `decision_note` | `VARCHAR(1000) NULL` | 接受或拒绝说明 |
| `accepted_at`、`cancelled_at`、`started_at`、`completed_at` | `TIMESTAMP(6) NULL` | 状态时间 |
| `active_slot_id` | `BIGINT GENERATED` | 活跃状态时等于 `slot_id`，否则为 NULL |

关键 DDL 约束：

```sql
active_slot_id BIGINT GENERATED ALWAYS AS (
  CASE
    WHEN status IN ('PENDING', 'ACCEPTED', 'IN_PROGRESS') THEN slot_id
    ELSE NULL
  END
) STORED,
UNIQUE KEY uk_appointment_active_slot (active_slot_id),
KEY idx_appointment_user (user_id, created_at DESC),
KEY idx_appointment_counselor (counselor_id, status, created_at DESC)
```

该生成列允许一个槽位保留多条被拒绝或取消的历史预约，但任何时刻只能有一条活跃预约。

### 10.4 咨询会话、记录与评价

| 表 | 关键字段 | 约束与用途 |
|---|---|---|
| `consultation_session` | `appointment_id`, `status`, `wrapped_data_key`, `key_version`, `started_at`, `ended_at`, `ended_by` | `UNIQUE(appointment_id)`；状态 `READY/ACTIVE/COMPLETED` |
| `consultation_message` | `session_id`, `sender_id`, `client_message_id`, `seq`, `ciphertext LONGBLOB`, `nonce BINARY(12)`, `sent_at`, `created_trace_id` | `UNIQUE(session_id, sender_id, client_message_id)`、`UNIQUE(session_id, seq)` |
| `consultation_record` | `session_id`, `summary_ciphertext LONGBLOB NULL`, `nonce`, `key_version`, `generated_at` | `UNIQUE(session_id)`；仅咨询双方可解密 |
| `consultation_review` | `appointment_id`, `user_id`, `counselor_id`, `rating TINYINT`, `content`, `reply`, `replied_at`, `is_visible` | `UNIQUE(appointment_id)`，`CHECK(rating BETWEEN 1 AND 5)` |

评价对外匿名展示，不返回 `user_id`。咨询师回复通过 `WHERE reply IS NULL` 的条件更新实现仅一次回复。管理员查询只返回预约、会话状态、时间和审计信息，不提供密文解密入口。

## 11. 通知模块

### 11.1 `notification`

| 主要字段 | 类型 | 说明 |
|---|---|---|
| `recipient_id` | `BIGINT` | 接收者 |
| `type` | `VARCHAR(50)` | 评论、点赞、关注、消息、预约、审核等稳定类型 |
| `actor_id` | `BIGINT NULL` | 动作发起者；系统通知为空 |
| `resource_type`、`resource_id` |  | 普通资源跳转目标；匿名资源通知中 `resource_id` 必须为空 |
| `target_ref_id` | `CHAR(36) NULL` | 匿名资源使用的 `anonymous_route_ref.id` |
| `title` | `VARCHAR(120)` | 通知标题 |
| `content` | `VARCHAR(500)` | 不含消息和咨询正文的摘要 |
| `event_id` | `CHAR(36)` | 来源 Outbox 事件 |
| `read_at` | `TIMESTAMP(6) NULL` | 已读时间 |

约束与索引：`UNIQUE(recipient_id, event_id, type)` 防止重复消费；`INDEX(recipient_id, read_at, created_at DESC, id DESC)` 支持未读数和游标分页；`CHECK(resource_id IS NULL OR target_ref_id IS NULL)` 禁止同时保存普通目标和匿名目标，系统通知允许两者均为空。匿名动作主体不得写入 `actor_id`，标题和摘要使用固定匿名文案。

### 11.2 `event_consumption`

| 字段 | 类型 | 说明 |
|---|---|---|
| `consumer_name` | `VARCHAR(100)` | 消费者名称 |
| `event_id` | `CHAR(36)` | 事件 ID |
| `consumed_at` | `TIMESTAMP(6)` | 成功消费时间 |
| `trace_id` | `CHAR(32)` | 消费链路 |

主键 `(consumer_name, event_id)`，用于所有需要数据库副作用的 Outbox 消费者幂等。

## 12. 通用基础表

### 12.1 `outbox_event`

现有迁移 `V20260721090000__common_create_outbox.sql` 提供基础表；C-02R 必须通过新的向前迁移补齐事件契约和租约字段，不修改原迁移：

- 主键 `event_id CHAR(36)`，业务幂等键 `event_key` 唯一。
- 增加 `schema_version INT NOT NULL` 和业务发生时间 `occurred_at TIMESTAMP(6) NOT NULL`；`created_at` 只表示 Outbox 记录入库时间。
- `payload_json` 仅含消费所需字段，不得包含密码、令牌、聊天正文、咨询正文、匿名身份或资质内容。
- 增加 `locked_by VARCHAR(100) NULL`、`locked_at TIMESTAMP(6) NULL`；调度索引为 `(status, next_attempt_at, event_id)`，超时恢复索引为 `(status, locked_at, event_id)`。
- 增加 `max_attempts INT NOT NULL`（默认 5）承载租约/通用分发失败上限，`attempts` 终态达到 `max_attempts` 后进入 `FAILED`；CHECK 同时校验 `attempts <= max_attempts`。
- 增加 `last_published_at TIMESTAMP(6) NULL` 记录最近一次成功发布时间，便于排障观察重发间隔；与 `published_at` 一起在标 `PUBLISHED` 时写入。
- `next_attempt_at` 调整为 `TIMESTAMP(6) NULL DEFAULT CURRENT_TIMESTAMP(6)`；`FAILED` 行写 NULL 表示无后续尝试，调度器据此跳过。
- 状态为 `PENDING`、`PROCESSING`、`PUBLISHED`、`FAILED`。
- 业务数据与 Outbox 事件必须在同一数据库事务提交。
- 匿名资源事件不得同时保存可回连到匿名资源的业务 ID 和真实 `recipient_id`；使用随机 `anonymous_route_ref.id` 作为聚合引用，载荷不重复携带目标。

分发器使用 `SELECT ... FOR UPDATE SKIP LOCKED` 分批领取到期事件，写入自身 `locked_by/locked_at` 后提交短事务；发布结果通过 `event_id + locked_by + status=PROCESSING` 条件更新。超过租约的记录才能恢复为 `PENDING`，恢复时增加尝试次数并记录错误 TraceId。

### 12.2 `audit_log`

沿用现有迁移 `V20260721090200__common_create_audit_log.sql`，保存 TraceId、SpanId、操作者、角色快照、动作、资源、结果、错误码、耗时和发生时间。

`audit_log` 是不可变表：应用运行账号只有 `INSERT` 和 `SELECT` 权限，不允许 `UPDATE` 或 `DELETE`；应用层不提供更新、删除 Mapper。审计内容不得包含密码、令牌、消息正文、咨询正文和文件正文。

匿名资源创建和匿名评论动作写审计时，`actor_id` 必须为空，`role_snapshot` 只记录非识别性角色，资源所有者由受保护的 `anonymous_identity_link` 管理。身份解锁、审核和处罚等后台动作记录真实操作者；普通管理员审计查询不得通过联表绕过身份解锁流程。

## 13. 关键事务与并发控制

### 13.1 预约槽位占用

提交预约在一个事务中执行：

1. `SELECT counselor_slot ... FOR UPDATE` 锁定槽位。
2. 校验槽位属于目标咨询师、开始时间在未来且状态为 `AVAILABLE`。
3. 插入 `PENDING` 预约；`uk_appointment_active_slot` 是并发最终防线。
4. 条件更新槽位为 `LOCKED` 并设置 `active_appointment_id`。
5. 插入不含敏感正文的 Outbox 事件后提交。

接受、拒绝、取消和完成统一先锁槽位再锁预约。拒绝或合法取消时，只有槽位仍指向当前预约才清空占用；完成时同时将预约和槽位置为 `COMPLETED`。状态更新必须带当前状态条件并检查影响行数为 1。

### 13.2 消息幂等与顺序

- 客户端生成 UUID `client_message_id`，唯一键避免断线重发产生重复消息。
- 会话序号 `seq` 在会话记录锁内递增，历史消息使用 `(conversation_id/session_id, seq)` 游标分页。
- 消息先持久化并写 Outbox，事务提交后再实时推送；推送失败不能回滚已持久化消息。

### 13.3 互动与评价

- 点赞、收藏、关注直接依赖复合主键处理重复请求。
- 评价依赖 `UNIQUE(appointment_id)`，提交前校验预约已完成且用户是预约方。
- 角色审核使用带当前状态的条件更新，角色授予与申请通过在同一事务完成。

## 14. 索引与查询策略

1. 用户内容流和消息历史使用稳定游标分页，游标至少包含排序时间/序号和 ID；禁止深页 `OFFSET` 扫描百万级消息。
2. 后台审核表可使用页码分页，但必须限定时间范围并使用状态联合索引。
3. 所有外键列建立索引；联合索引顺序遵循“等值条件、范围条件、排序字段”。
4. TraceId 只在 `audit_log`、消息、举报、审核、预约等确有排障需求的核心落点索引，避免全表无差别索引。
5. 列表查询禁止 `SELECT *`，匿名和咨询相关查询使用专门投影，避免敏感列进入普通 DTO。
6. 预期首版容量为 1 万用户、10 万帖子、100 万消息，应使用该量级数据执行 `EXPLAIN ANALYZE` 和分页压测。

## 15. 加密、权限与数据保留

### 15.1 加密信封

加密记录至少保存 `ciphertext`、96 位随机 `nonce` 和 `key_version`；认证标签可附在密文尾部。匿名/咨询会话采用随机数据密钥，数据库只保存被主密钥包裹后的数据密钥。主密钥由环境变量或 Docker Secret 注入，并支持读取旧版本和使用当前版本写入。

### 15.2 最小权限

- Flyway 使用独立迁移账号；应用运行账号不能修改迁移历史和数据库结构。
- `audit_log` 对运行账号仅开放 `INSERT/SELECT`。
- 匿名身份表、资质文件和加密正文通过独立 Repository 和授权服务访问，普通管理查询不选取这些列。
- 生产备份按敏感数据处理并加密，恢复演练不得使用真实用户数据。

### 15.3 保留与清理

| 数据 | 第一版策略 |
|---|---|
| 匿名问候、聊天正文与身份映射 | 请求或会话进入终态 30 天后清除问候/消息密文、参与者身份密文、查询令牌和包裹数据密钥，保留会话内参与者 ID 与最小审计元数据 |
| 匿名路由引用 | 关联通知、问候和申诉仍在保留期时保留；失效后清除目标密文 |
| 帖子、评论 | 软删除；达到后续确认的保留期限后再匿名化或物理清理 |
| 咨询正文和记录 | 保留期限尚未在 PRD 中冻结；实现清理任务前必须完成产品和合规评审 |
| 资质材料 | 认证及申诉所需期限内加密保留；过期策略需在文件模块门禁中确认 |
| 审计日志 | 不随业务内容删除；具体在线/归档期限在部署前确认 |
| 刷新会话 | 过期或撤销后按安全审计窗口批量清理 |

用户注销需求未纳入第一版。在后续加入注销前，必须先定义内容归属匿名化、咨询记录、举报证据和法定保留之间的处理规则。

## 16. Flyway 迁移批次

| 批次 | 表范围 | 归属模块 |
|---|---|---|
| D-00 | `outbox_event` 基础表、C-02R 租约/事件版本修订、`audit_log`、`scheduled_task_run`、`event_consumption` | common |
| D-01 | 用户、角色、权限、认证会话、志愿者申请 | user |
| D-02 | `stored_file` 及加密元数据 | common-file/common-crypto |
| D-03 | 帖子、匿名身份/路由、评论、话题、情绪标签、互动 | community |
| D-04 | 检测规则、举报、审核、用户处罚、危机事件/备注、身份解锁 | moderation |
| D-05 | 用户屏蔽、普通私信请求/会话/消息、匿名请求/参与者/会话/消息 | messaging |
| D-06 | 咨询师认证、主页、擅长领域、排班、槽位、预约 | counseling |
| D-07 | 咨询会话、消息、记录、评价 | counseling |
| D-08 | 通知 | notification |

迁移版本使用全局递增的 UTC 时间戳：`VyyyyMMddHHmmss__module_description.sql`。每个业务单元开始前，应把对应表的字段长度、枚举、状态迁移、外键删除行为和 API 契约一起冻结，并用 Testcontainers MySQL 验证迁移、约束和并发事务。

## 17. 待确认事项

以下事项不阻塞当前逻辑设计，但必须在对应模块开发前关闭：

1. 头像和咨询师资质材料的格式、大小、数量及恶意文件检测规则。
2. 咨询记录正文的精确定义、保留期限以及用户注销后的匿名化或清理策略。
3. 审计日志、举报证据和资质材料的在线保留与归档年限。
4. 中文帖子全文检索是否只使用 MySQL，或在后续版本引入独立搜索服务。

## 18. 修改记录

| 日期 | 版本 | 修改内容 |
|---|---|---|
| 2026-07-21 | v1.0-draft | 创建首版逻辑数据库设计 |
| 2026-07-21 | v1.1-draft | 修复匿名身份旁路、统一状态代码、补充 Outbox 租约、拆分私信请求、增加活跃唯一约束和多选情绪标签 |
| 2026-07-21 | v1.2-development | 同步 PRD/API，增加危机事件备注，明确普通私信存储、内部槽位状态、管理员生命周期，并修正屏蔽与处罚表归属 |

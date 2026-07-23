# 心岛本地部署（I-01A/B + I-02A/B + Q-01）

本目录与仓库根的 `docker-compose.yml` 共同定义心岛第一版本地开发基础设施。
I-01A 范围提供开发用 MySQL、Redis、存储卷和健康检查；I-01B 在此基础上补齐独立迁移账号、受限运行账号、Compose Secret 与一次性 Flyway 容器。Q-01 加入真实 Spring Boot 应用容器和 Nginx 网关闭环。

| 能力 | 归属单元 | 说明 |
|---|---|---|
| MySQL / Redis / 存储卷 / 健康检查 | I-01A（本轮） | `docker-compose.yml` 与 `docker/mysql`、`docker/redis` |
| 独立迁移账号 / 受限运行账号 / Secret / 一次性迁移容器 | I-01B（本轮） | `docker/mysql/init/*.sh` 首启建账号，`db-migrate` 一次性容器执行 Flyway 与权限回调 |
| Nginx 网关（HTTP/WebSocket 代理、安全头、握手限流） | I-02A / I-02B | 根目录 `gateway/` 已提供 HTTP 与 WebSocket 代理 |
| 后端镜像构建与编排 | Q-01 | 多阶段 Java 21 镜像、非 root 应用进程、持久文件卷、迁移成功后启动 |

## 镜像版本与 Testcontainers 对齐

- `mysql:8.4.5`，与 `backend/**/MySQLContainer("mysql:8.4.5")` 完全一致，避免环境间事务/时区行为漂移。
- `redis:7-alpine`：当前 .env 默认值。第一版唯一可访问的 Redis 镜像来自本地镜像加速，仅选择稳定 v7 系列。C-05 `common-redis` 引入 Testcontainers Redis 时，须以具体小版本（如 `7.4.x`）作为该单元 Testcontainers 与 Compose 的统一基线，并在本文件记录 ADR；期间不得自行替换为不同大版本。
- `m.daocloud.io/docker.io/flyway/flyway:11.20.3`：Docker Hub 不可达时使用的同版本 Flyway 镜像代理。通过 `.env` 中的 `FLYWAY_IMAGE` 覆盖为团队批准的镜像地址。

## 启动

```powershell
cp .env.example .env       # 填入或保留默认；.env 不得提交
docker compose up --build -d
docker compose ps           # mysql、redis、nginx healthy；db-migrate exited (0)；heart-island-app running
Invoke-WebRequest http://localhost:8080/api/actuator/health
```

镜像构建使用 BuildKit 的 Maven 缓存挂载；首次构建仍需要访问 Maven 仓库，后续构建会复用依赖缓存。构建完成后可检查镜像内的最新应用 JAR、入口脚本和非 root 运行用户：

```powershell
.\docker\q01\verify-image.ps1
```

I-01A 已存在的数据卷不会重新执行 MySQL 首启账号脚本。启动链为 `mysql`/`redis` 健康检查、一次性 `db-migrate`、`heart-island-app`、`nginx`。需要全新环境时，应先完成备份，再在明确确认后执行 `docker compose down -v`。

## 验收点（I-01A + I-01B）

1. `docker compose config` 解析正确，无未定义变量。
2. 空卷启动：`docker compose up --build -d` 后 MySQL/Redis/Nginx 健康，`db-migrate` 成功退出，`/api/actuator/health` 返回 `UP`。
3. Testcontainers 与 Compose 版本一致：MySQL 镜像与 `MySQLContainer("mysql:8.4.5")` 一致。
4. 数据持久化：写入测试数据后 `docker compose restart mysql`，验证数据库仍在；`docker compose down -v` 才彻底清理。
5. `db-migrate` 只持有 migration 账号密码；运行账号密码仅经 Secret 注入，未写入镜像、仓库文件或 Compose 日志。
6. `heart_island_app` 账号无 `flyway_schema_history` 权限，且对 `audit_log` 仅有 `SELECT` / `INSERT`。

## 备份与恢复演练

备份应在数据库容器中执行，并将导出文件保存在受访问控制的目录。以下命令仅适用于本地开发环境，导出内容仍可能含敏感数据：

```powershell
New-Item -ItemType Directory -Force data/backups | Out-Null
docker compose exec -T mysql sh -c 'mysqldump -uroot -p"$(cat /run/secrets/mysql_root_password)" --single-transaction --routines --events heart_island > /tmp/heart_island.sql'
docker compose cp mysql:/tmp/heart_island.sql data/backups/heart_island.sql
```

恢复前必须在隔离环境中验证备份。创建新的空数据库、导入、检查 Flyway 版本和健康接口后，才能把相同流程用于灾难恢复。不得覆盖正在使用的数据库，也不得把备份提交到 Git。

## 演示数据

服务健康后可通过网关生成两个随机本地演示账号、一条动态、点赞和关注关系。脚本仅调用公开 API，不绕过密码哈希、鉴权或审计边界，并在控制台输出本次生成的临时登录信息：

```powershell
.\docker\demo\seed.ps1 -GatewayUrl http://localhost:8080
```

## Q-01 WebSocket 与性能基线

隔离 Q-01 环境使用 `http://localhost:8088`，先确保 `heart-island-q01` Compose 项目已启动：

```powershell
.\docker\q01\stomp-smoke.ps1 -GatewayUrl http://localhost:8088
.\docker\q01\baseline.ps1 -GatewayUrl http://localhost:8088 -HttpRequests 100 -WebSocketConnections 8 -MessageSamples 20
```

smoke 脚本验证 Origin 拒绝、JWT CONNECT、用户队列订阅和普通私信双端投递。基线脚本记录本机配置、HTTP P95、实际保持的 WebSocket 连接数和 STOMP 消息延迟；网关握手限流为 10 次/分钟，正式容量压测必须使用隔离限流配置并单独记录。

## 凭据来源

`.env` 是唯一凭据来源。MySQL root / migration / app 三个密码通过 Compose top-level `secrets` 从环境变量映射到 `/run/secrets/*`，容器只读取文件，不把密码烘焙进镜像。Redis 仍沿用环境变量驱动的本地开发密码。

## 首个超级管理员

后端运行时会可选导入 `/run/secrets/` 的 Spring configtree。生产部署仅在首次空库启动时挂载两个一次性 Secret，并将其 target 文件名设为：

- `heart-island.security.bootstrap.super-admin.email`
- `heart-island.security.bootstrap.super-admin.password`

引导组件只会在没有活跃 `SUPER_ADMIN` 角色时创建账号，使用 BCrypt 入库并强制首次改密；成功后应移除这两个 Secret。任何运行日志、审计事件、数据库表和命令输出均不得包含该密码。当前 Compose 不包含后端服务，因此不把超级管理员凭据写进 `.env` 或基础设施容器；后端镜像编排接入时必须使用上述 target 名称挂载 Secret。

## 账号模型

- `root`：仅 MySQL 首次空卷初始化使用，不提供给应用或 Flyway；首启脚本会清空 app 账号权限。
- `heart_island_migration`：供 `db-migrate` 一次性容器使用，负责执行 Flyway 迁移和表级授权回调。
- `heart_island_app`：供后端运行时使用，只持有业务表所需权限；`audit_log` 禁止 `UPDATE/DELETE`，`flyway_schema_history` 无任何权限。

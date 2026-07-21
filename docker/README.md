# 心岛本地开发基础设施（I-01A）

本目录与仓库根的 `docker-compose.yml` 共同定义心岛第一版本地开发基础设施。
I-01A 范围：开发用 MySQL、Redis、存储卷和健康检查。**不**包含 Web 后端容器、Nginx 网关、迁移/运行账号分离（见下表）。

| 能力 | 归属单元 | 说明 |
|---|---|---|
| MySQL / Redis / 存储卷 / 健康检查 | I-01A（本轮） | `docker-compose.yml` 与 `docker/mysql`、`docker/redis` |
| 独立迁移账号 / 受限运行账号 / Secret / 一次性迁移容器 | I-01B | 将在 `docker/mysql/init/` 增加 SQL，并新增一次性迁移 service |
| Nginx 网关（HTTP/WebSocket 代理、安全头、握手限流） | I-02A / I-02B | 将在仓库根新增 `gateway/` 目录 |
| 后端镜像构建与编排 | C-10 / Q-01 | 此处仅起基础设施，后端先以本地 `mvnw` 运行 |

## 镜像版本与 Testcontainers 对齐

- `mysql:8.4.5`，与 `backend/**/MySQLContainer("mysql:8.4.5")` 完全一致，避免环境间事务/时区行为漂移。
- `redis:7-alpine`：当前 .env 默认值。第一版唯一可访问的 Redis 镜像来自本地镜像加速，仅选择稳定 v7 系列。C-05 `common-redis` 引入 Testcontainers Redis 时，须以具体小版本（如 `7.4.x`）作为该单元 Testcontainers 与 Compose 的统一基线，并在本文件记录 ADR；期间不得自行替换为不同大版本。

## 启动

```powershell
cp .env.example .env       # 填入或保留默认；.env 不得提交
docker compose up -d
docker compose ps           # mysql 与 redis 两服务均应为 healthy
```

## 验收点（I-01A）

1. `docker compose config` 解析正确，无未定义变量。
2. 空卷启动：`docker compose down -v && docker compose up -d` 后两个服务均在 `start_period` 内进入 `healthy`。
3. Testcontainers 与 Compose 版本一致：MySQL 镜像与 `MySQLContainer("mysql:8.4.5")` 一致。
4. 数据持久化：写入测试数据后 `docker compose restart mysql`，验证数据库仍在；`docker compose down -v` 才彻底清理。

## 凭据来源

`.env` 是唯一凭据来源。Compose 通过 `${VAR:-default}` 注入；Redis 密码通过命令行参数注入容器，配置文件不含明文。I-01B 会进一步改为 Docker Secret 与一次性迁移容器。
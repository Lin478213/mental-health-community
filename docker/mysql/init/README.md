# 此目录挂载到 MySQL 容器的 /docker-entrypoint-initdb.d/，仅在数据卷为空（首次启动）时执行。
# I-01A 范围内不放置任何初始化脚本。I-01B 将在此放置：
# - 01-create-migration-user.sql：独立迁移账号；
# - 02-grant-app-user.sql：受限运行账号（仅 INSERT/SELECT 到 audit_log，对业务表 CRUD，禁止修改迁移历史与审计）。
# 放置文件名必须以 `数字_` 前缀保证执行顺序，且所有 SQL 必须可幂等或仅依赖首次空库。
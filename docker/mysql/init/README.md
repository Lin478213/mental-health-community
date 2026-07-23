# 此目录挂载到 MySQL 容器的 /docker-entrypoint-initdb.d/，仅在数据卷为空（首次启动）时执行。
# I-01B 起使用 shell 脚本而不是提交带明文密码的 SQL：
# - 01-create-db-users.sh：读取 Docker Secret，创建 migration / app 两个账号；
#   migration 账号拥有目标库 DDL/DML 与授权能力，app 账号先清空权限。
# 运行账号最终权限不在这里直接授予，而是由 Flyway `afterMigrate` 回调在每次迁移后补齐，
# 确保权限始终与最新表结构对齐，并且不会误给 `flyway_schema_history`、`audit_log UPDATE/DELETE`。
# 放置文件名必须以 `数字_` 前缀保证执行顺序，脚本需满足空卷首启可重复执行。

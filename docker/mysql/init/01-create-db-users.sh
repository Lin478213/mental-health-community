#!/bin/sh
set -eu

root_password="$(cat /run/secrets/mysql_root_password)"
migration_password="$(cat /run/secrets/mysql_migration_password)"
app_password="$(cat /run/secrets/mysql_app_password)"
database="${MYSQL_DATABASE}"
migration_user="${MYSQL_MIGRATION_USER}"
app_user="${MYSQL_APP_USER}"

mysql --protocol=socket -uroot -p"${root_password}" <<SQL
CREATE USER IF NOT EXISTS '${migration_user}'@'%' IDENTIFIED BY '${migration_password}';
CREATE USER IF NOT EXISTS '${app_user}'@'%' IDENTIFIED BY '${app_password}';

ALTER USER '${migration_user}'@'%' IDENTIFIED BY '${migration_password}';
ALTER USER '${app_user}'@'%' IDENTIFIED BY '${app_password}';

GRANT ALL PRIVILEGES ON \`${database}\`.* TO '${migration_user}'@'%' WITH GRANT OPTION;
REVOKE ALL PRIVILEGES, GRANT OPTION FROM '${app_user}'@'%';
FLUSH PRIVILEGES;
SQL

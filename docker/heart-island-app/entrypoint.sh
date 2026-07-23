#!/bin/sh
set -eu

storage_root="${STORAGE_ROOT:-/var/lib/heart-island/storage}"
mkdir -p "$storage_root"
chown -R heartisland:heartisland "$storage_root"

exec su -s /bin/sh heartisland -c 'exec /opt/java/openjdk/bin/java -jar /app/app.jar'

#!/bin/sh
# 只使用一次性容器。端口随机分配且只监听本机，不读取应用数据库配置。
set -eu
cd "$(dirname "$0")/.."
mysql_id=''
redis_id=''
cleanup() {
    if [ -n "$mysql_id" ]; then docker rm -fv "$mysql_id" >/dev/null; fi
    if [ -n "$redis_id" ]; then docker rm -fv "$redis_id" >/dev/null; fi
}
trap cleanup EXIT
trap 'exit 1' INT TERM
MYSQL_PASSWORD=$(openssl rand -hex 20)
export MYSQL_PASSWORD
mysql_id=$(docker run --rm -d -p 127.0.0.1::3306 -e MYSQL_RANDOM_ROOT_PASSWORD=yes \
    -e MYSQL_DATABASE=icee_test -e MYSQL_USER=icee_test -e MYSQL_PASSWORD "${MYSQL_IMAGE:-mysql:8.4}")
redis_id=$(docker run --rm -d -p 127.0.0.1::6379 "${REDIS_IMAGE:-redis:7-alpine}")
ICEE_MYSQL_PORT=$(docker port "$mysql_id" 3306/tcp | cut -d: -f2)
ICEE_REDIS_PORT=$(docker port "$redis_id" 6379/tcp | cut -d: -f2)
export ICEE_MYSQL_PORT ICEE_REDIS_PORT ICEE_STORAGE_TEST=isolated
attempt=0
until docker exec "$mysql_id" mysqladmin ping -h127.0.0.1 --silent >/dev/null 2>&1; do
    attempt=$((attempt + 1))
    if [ "$attempt" -ge 90 ]; then echo "MySQL 启动超时" >&2; exit 1; fi
    sleep 1
done
sh scripts/verify.sh "-Diceeboot.test.redis-server=$PWD/scripts/test-redis-server.sh" "$@"

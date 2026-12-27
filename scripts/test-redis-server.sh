#!/bin/sh
# 供 Redis 子进程测试调用。每个测试类独占实例，允许测试在实例内执行 FLUSHDB。
set -eu
[ "${ICEE_STORAGE_TEST:-}" = isolated ] || exit 1
[ "$1" = --bind ] && [ "$2" = 127.0.0.1 ] && [ "$3" = --port ] || exit 1
case "$4" in ''|*[!0-9]*) exit 1 ;; esac
exec docker run --rm -p "127.0.0.1:$4:6379" "${REDIS_IMAGE:-redis:7-alpine}"

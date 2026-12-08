#!/bin/sh
set -eu

if [ -z "${REDIS_PASSWORD:-}" ]; then
  echo "ERROR: la variable de entorno REDIS_PASSWORD no está definida." >&2
  exit 1
fi

ACL_SRC="/usr/local/etc/redis/users.acl.template"
ACL_OUT="/tmp/users.acl"

sed "s/__REDIS_PASSWORD__/${REDIS_PASSWORD}/g" "$ACL_SRC" > "$ACL_OUT"
chmod 600 "$ACL_OUT"

exec redis-server /usr/local/etc/redis/redis.conf --aclfile "$ACL_OUT"

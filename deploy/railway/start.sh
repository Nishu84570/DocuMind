#!/bin/sh

set -eu

export PORT="${PORT:-8080}"

# Do not silently use temporary storage in Railway.
if [ -n "${RAILWAY_ENVIRONMENT_ID:-}" ] &&
   [ "${RAILWAY_VOLUME_MOUNT_PATH:-}" != "/data" ]; then
    echo "ERROR: Attach a persistent Railway volume at /data."
    exit 1
fi

mkdir -p /data/documents /data/uploads

chown -R documind:documind /data/documents /data/uploads

chmod 700 /data/documents /data/uploads

echo "Starting DocuMind backend..."

su-exec documind:documind env -u PORT \
    SERVER_PORT=9090 \
    SERVER_ADDRESS=127.0.0.1 \
    DOCUMENT_STORAGE_ROOT=/data/documents \
    UPLOAD_STORAGE_ROOT=/data/uploads \
    java -jar /app/documind.jar &

backend_pid=$!

echo "Starting DocuMind frontend on port $PORT..."

su-exec documind:documind \
    caddy run \
    --config /etc/caddy/Caddyfile \
    --adapter caddyfile &

web_pid=$!

shutdown() {
    trap - TERM INT

    kill -TERM "$backend_pid" "$web_pid" 2>/dev/null || true

    wait "$backend_pid" 2>/dev/null || true
    wait "$web_pid" 2>/dev/null || true
}

trap 'shutdown; exit 0' TERM INT

while kill -0 "$backend_pid" 2>/dev/null &&
      kill -0 "$web_pid" 2>/dev/null; do
    sleep 2
done

echo "A DocuMind process exited unexpectedly."

shutdown

exit 1

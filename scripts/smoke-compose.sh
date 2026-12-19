#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
project="retrochat-smoke-$(openssl rand -hex 6)"
RETROCHAT_DB_PASSWORD="$(openssl rand -hex 24)"
export RETROCHAT_DB_PASSWORD
export RETROCHAT_DB_PORT=0
export RETROCHAT_HTTP_PORT=0
compose=(docker compose --project-name "$project")

cleanup() {
    local result=$?
    if [[ "$result" -ne 0 ]]; then
        "${compose[@]}" ps --all || true
        "${compose[@]}" logs --tail 60 || true
    fi
    "${compose[@]}" down --volumes --rmi local
    return "$result"
}
trap cleanup EXIT

"${compose[@]}" up --build --wait --wait-timeout 120
base_url="http://$("${compose[@]}" port frontend 8080)"
page="$(curl --fail --silent --show-error --max-time 10 "$base_url/")"
[[ "$page" == *'aria-label="Open RetroChat"'* ]]

health="$(curl --fail --silent --show-error --max-time 10 "$base_url/api/health/readiness")"
[[ "$health" == '{"status":"UP"}' ]]

ws_response="$(curl --silent --show-error --max-time 10 --include \
    -H 'Accept: application/json' -H 'Connection: Upgrade' -H 'Upgrade: websocket' "$base_url/ws")"
case "$ws_response" in
    'HTTP/1.1 404 '*)
        [[ "$ws_response" == *'"path":"/ws"'* ]]
        ;;
    'HTTP/1.1 401 '*|'HTTP/1.1 403 '*)
        ;;
    *)
        echo "Unexpected response from the WebSocket proxy path." >&2
        exit 1
        ;;
esac

echo "Compose smoke passed: Nuxt shell, PostgreSQL-backed readiness and WebSocket proxy path."

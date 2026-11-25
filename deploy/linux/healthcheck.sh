#!/usr/bin/env bash
set -euo pipefail

target=${1:-backend}
case "$target" in
    backend) origin=http://127.0.0.1:8080; admin=/admin ;;
    https://*) origin=${target%/}; admin=/api ;;
    *) echo "Usage: bash healthcheck.sh backend|https://domain" >&2; exit 2 ;;
esac

http=(curl --silent --show-error --connect-timeout 3 --max-time 8 --noproxy '*')
"${http[@]}" --fail "$origin/user/merchants?page=1&pageSize=1" | python3 -c '
import json, sys
result = json.load(sys.stdin)
if result.get("code") != 1 or not isinstance((result.get("data") or {}).get("records"), list):
    sys.exit("Merchant discovery returned an unexpected response")
'

for route in "$admin/shop/status" /platform/auth/me; do
    status=$("${http[@]}" -o /dev/null -w '%{http_code}' "$origin$route")
    if [[ "$status" != 401 ]]; then
        echo "Expected HTTP 401 for $route, got $status" >&2
        exit 1
    fi
done
if [[ "$target" != backend ]]; then
    "${http[@]}" --fail "$origin/" | python3 -c '
import sys
if b"id=\"app\"" not in sys.stdin.buffer.read():
    sys.exit("Admin page is missing the application root")
'
fi
echo "Health check passed for $origin"

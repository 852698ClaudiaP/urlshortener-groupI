#!/usr/bin/env bash
# Level-4 cross-replica fan-out verification for Feature 0007 (Live Click Stream).
# Requires the broker Compose stack:
#   ./gradlew bootJar
#   SPRING_PROFILES_ACTIVE=docker,broker docker compose --profile broker up --build -d
# Usage: ./scripts/verify-live-stream.sh [BASE_URL] [TARGET_URL]
set -euo pipefail

BASE="${1:-http://localhost:8080}"
TARGET_URL="${2:-https://www.google.com}"
SSE_LOG="$(mktemp)"
CURL_PID=""

cleanup() {
  if [[ -n "$CURL_PID" ]]; then
    kill "$CURL_PID" 2>/dev/null || true
    wait "$CURL_PID" 2>/dev/null || true
  fi
  rm -f "$SSE_LOG"
}
trap cleanup EXIT

echo "== 1. Create short URL via LB ($BASE) =="
CREATE_RESP="$(curl -fsS -X POST "$BASE/api/link" -d "url=$TARGET_URL")"
echo "$CREATE_RESP"
HASH="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["hash"])' <<<"$CREATE_RESP")"

echo "== 2. Open SSE stream for hash=$HASH =="
curl -Ns "$BASE/api/streaming/clicks/$HASH" > "$SSE_LOG" &
CURL_PID=$!

SERVED_BY=""
for _ in $(seq 1 30); do
  if grep -q '^event:connected' "$SSE_LOG" 2>/dev/null || grep -q '^event: connected' "$SSE_LOG" 2>/dev/null; then
    SERVED_BY="$(python3 - "$SSE_LOG" <<'PY'
import json, sys
with open(sys.argv[1]) as f:
    for line in f:
        if line.startswith("data:"):
            payload = json.loads(line[5:].strip())
            if payload.get("status") == "connected":
                print(payload.get("replica", ""))
                break
PY
)"
    [[ -n "$SERVED_BY" ]] && break
  fi
  sleep 0.2
done

if [[ -z "$SERVED_BY" ]]; then
  echo "FAIL: Did not receive initial SSE connected event"
  cat "$SSE_LOG"
  exit 1
fi
echo "SSE client connected to replica: $SERVED_BY"

echo "== 3. Trigger redirects via LB until both replicas handle clicks =="
for i in $(seq 1 8); do
  CODE="$(curl -s -o /dev/null -w "%{http_code}" "$BASE/$HASH")"
  test "$CODE" = "307"
  sleep 0.25
done

sleep 1.5
echo "== 4. Inspect received SSE click events =="
python3 - "$SSE_LOG" "$HASH" "$SERVED_BY" <<'PY'
import json, sys

log_path, expected_hash, served_by = sys.argv[1], sys.argv[2], sys.argv[3]
clicks = []
with open(log_path) as f:
    for line in f:
        if line.startswith("data:"):
            payload = json.loads(line[5:].strip())
            if payload.get("hash") == expected_hash:
                clicks.append(payload)

sources = sorted({c.get("sourceReplica") for c in clicks})
cross_replica = [c for c in clicks if c.get("sourceReplica") != served_by]

print(f"Total clicks received on SSE ({served_by}): {len(clicks)}")
print(f"Source replicas observed: {sources}")
print(f"Cross-replica deliveries (sourceReplica != {served_by}): {len(cross_replica)}")

if not clicks:
    print("FAIL: Zero clicks received on SSE stream")
    sys.exit(1)
if not cross_replica:
    print("FAIL: No cross-replica click observed (check RabbitMQ broker profile)")
    sys.exit(1)

print("PASS: Cross-replica RabbitMQ fan-out verified!")
PY

#!/usr/bin/env bash
#
# One command: bring up Postgres and Kafka, start the service, and drive a full demo
# scenario through the real API.
#
#   trades in  ->  duplicate replayed  ->  affirm  ->  T+1 settlement  ->  counterparty
#   statement with injected breaks  ->  the exception queue
#
# Nothing here is mocked. Every step is an HTTP call against the running service, and the
# output is whatever the service actually returned.
#
# Usage:
#   ./run.sh            full demo (starts infra, starts app, runs scenario, leaves it up)
#   ./run.sh --down     stop the app and tear the infra down
#
set -euo pipefail
cd "$(dirname "$0")"

API="http://localhost:8080/api/v1"
APP_PID_FILE="target/app.pid"
COMPOSE="docker compose -f docker/docker-compose.yml"

# Java 21 is required. Prefer JAVA_HOME, then a Homebrew openjdk@21.
if [[ -z "${JAVA_HOME:-}" ]]; then
  for c in /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
           /usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home; do
    [[ -x "$c/bin/java" ]] && export JAVA_HOME="$c" && break
  done
fi

# Colima, Rancher and rootless Docker do not use /var/run/docker.sock.
if [[ -z "${DOCKER_HOST:-}" ]]; then
  for s in "$HOME/.colima/default/docker.sock" "$HOME/.rd/docker.sock" \
           "$HOME/.docker/run/docker.sock" /var/run/docker.sock; do
    [[ -S "$s" ]] && export DOCKER_HOST="unix://$s" && break
  done
fi

say() { printf '\n\033[1m== %s\033[0m\n' "$1"; }

if [[ "${1:-}" == "--down" ]]; then
  [[ -f "$APP_PID_FILE" ]] && kill "$(cat "$APP_PID_FILE")" 2>/dev/null || true
  rm -f "$APP_PID_FILE"
  $COMPOSE down -v
  echo "stopped."
  exit 0
fi

say "starting Postgres and Kafka"
$COMPOSE up -d
until $COMPOSE ps --format json | grep -q '"Health":"healthy".*postgres' 2>/dev/null || \
      docker exec ledgerline-postgres pg_isready -U ledgerline -d ledgerline >/dev/null 2>&1; do
  sleep 1
done
echo "postgres ready"

say "starting ledgerline"
mkdir -p target
mvn -q -B spring-boot:run > target/app.log 2>&1 &
echo $! > "$APP_PID_FILE"
until curl -sf http://localhost:8080/actuator/health >/dev/null 2>&1; do
  if ! kill -0 "$(cat "$APP_PID_FILE")" 2>/dev/null; then
    echo "app failed to start, see target/app.log"; tail -30 target/app.log; exit 1
  fi
  sleep 2
done
echo "service up on :8080 (Swagger at http://localhost:8080/swagger-ui.html)"

TRADE_DATE=$(date -u +%Y-%m-%d)

post_trade() { # idempotencyKey tradeRef instrument side qty price
  curl -sS -X POST "$API/trades" -H 'Content-Type: application/json' -d "{
    \"idempotencyKey\": \"$1\", \"tradeRef\": \"$2\", \"counterparty\": \"GOLDMAN-PRIME\",
    \"instrument\": \"$3\", \"side\": \"$4\", \"quantity\": $5, \"price\": $6,
    \"currency\": \"USD\", \"tradeDate\": \"$TRADE_DATE\" }"
}

say "capturing three trades"
post_trade key-001 TRD-001 AAPL BUY  1000 187.25; echo
post_trade key-002 TRD-002 MSFT SELL  500 412.10; echo
post_trade key-003 TRD-003 NVDA BUY   250 129.80; echo

say "replaying TRD-001 with the same idempotency key (must not double-book)"
post_trade key-001 TRD-001 AAPL BUY 1000 187.25; echo
echo "^ same trade id returned, and the ledger below still balances"

say "affirming and running settlement"
for id in 1 2 3; do curl -sS -X POST "$API/trades/$id/affirm" >/dev/null; done
curl -sS -X POST "$API/settlement/run"; echo

say "ingesting the counterparty statement (two breaks injected on purpose)"
curl -sS -X POST "$API/reconciliation/statements?counterparty=GOLDMAN-PRIME&statementDate=$TRADE_DATE" \
  -F "file=@docs/sample-statement.csv"; echo

say "the exception queue"
curl -sS "$API/reconciliation/breaks?status=OPEN"; echo

say "ledger accounts (debits and credits must net to zero)"
curl -sS "$API/accounts"; echo

say "done"
echo "app log: target/app.log     tear down: ./run.sh --down"

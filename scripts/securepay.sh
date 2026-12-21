#!/usr/bin/env bash
# SecurePay Core launcher (Linux/macOS/WSL/Git Bash).  Usage: securepay.sh up | stop | rebuild | reset [--force]
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
ENV_FILE=".env"
CMD="${1:-up}"; shift || true
FORCE=""; MODE=""
for a in "$@"; do case "$a" in --force) FORCE="--force" ;; --https) MODE=https ;; --http) MODE=http ;; esac; done
MARKER=".https"   # present = the gateway runs in HTTPS mode
use_compose_files() { if [ "$1" = "yes" ]; then export COMPOSE_PATH_SEPARATOR=":" COMPOSE_FILE="docker-compose.yml:docker-compose.https.yml"; fi; }

fail() { printf '\nERROR: %s\n' "$1" >&2; exit 1; }
step() { printf '\n==> %s\n' "$1"; }
secret() { LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c "${1:-32}" || true; }  # tr gets SIGPIPE when head is done
get() { grep -E "^$1=" "$ENV_FILE" 2>/dev/null | head -n1 | cut -d= -f2- | tr -d '\r' || true; }
need() { # need KEY VALUE: add KEY only when missing or empty
  if [ -z "$(get "$1")" ]; then
    sed -i.bak "/^$1=/d" "$ENV_FILE" 2>/dev/null && rm -f "$ENV_FILE.bak"
    printf '%s=%s\n' "$1" "$2" >>"$ENV_FILE"
    ADDED+=("$1")
  fi
}

prereqs() {
  step "Checking prerequisites"
  command -v docker >/dev/null 2>&1 || fail "Docker is not installed or not on PATH."
  docker info >/dev/null 2>&1 || fail "The Docker engine is not running. Start Docker and try again."
  docker compose version >/dev/null 2>&1 || fail "Docker Compose v2 is required (the 'docker compose' command)."
  echo "Docker and Docker Compose are available."
}

prepare_env() {
  step "Preparing .env (secrets stay on this machine and are never committed)"
  touch "$ENV_FILE"; chmod 600 "$ENV_FILE" 2>/dev/null || true
  ADDED=()
  local root
  if [ -z "$(get MYSQL_ROOT_PASSWORD)" ] && [ -n "$(docker volume ls -q --filter name=mysql-data 2>/dev/null)" ]; then
    echo "Existing database found: keeping its current root password. Run reset-environment to rotate it."
    root=securepay
  else
    root="$(secret 32)"
  fi
  need INTERNAL_SECRET "$(secret 48)"
  need LEDGER_USER ledger-svc
  need LEDGER_PASSWORD "$(secret 32)"
  need MYSQL_ROOT_PASSWORD "$root"
  for k in USER AUTH CONFIG PAYMENT LEDGER NOTIFICATION; do need "${k}_DB_PASSWORD" "$(secret 32)"; done
  for k in ADMIN USER AUTH PAYMENT NOTIFICATION; do need "KAFKA_${k}_PASSWORD" "$(secret 32)"; done
  need AUTH_BOOTSTRAP_ADMIN_USERNAME admin
  need GRAFANA_ADMIN_PASSWORD "$(secret 24)"
  need AUTH_BOOTSTRAP_ADMIN_PASSWORD "Aa1$(secret 20)"
  need AUTH_BOOTSTRAP_ADMIN_EMAIL admin@securepay.local
  if [ "${#ADDED[@]}" -gt 0 ]; then echo "Generated: ${ADDED[*]}"; else echo ".env is complete."; fi
}

show_failure() {
  echo; docker compose ps -a || true
  echo; echo "To see why a service failed:  docker compose logs --tail 80 <service-name>"
  echo "If port 3000 is already in use, stop whatever is using it and run this again."
}

start() {
  prereqs
  [ "$MODE" = "https" ] && echo https >"$MARKER"
  [ "$MODE" = "http" ] && rm -f "$MARKER"
  USE_HTTPS=no; [ -f "$MARKER" ] && USE_HTTPS=yes
  use_compose_files "$USE_HTTPS"
  prepare_env
  if [ "$1" = "nocache" ]; then step "Rebuilding images from scratch"; docker compose build --no-cache || { show_failure; fail "Image build failed."; }; fi
  step "Building, starting and waiting for every service to be healthy (the first run takes several minutes)"
  local args=(up -d --build --wait)
  if docker compose up --help 2>&1 | grep -q -- '--wait-timeout'; then args+=(--wait-timeout 600); fi
  docker compose "${args[@]}" || { show_failure; fail "The stack did not become healthy."; }
  step "Checking the gateway"
  if command -v curl >/dev/null 2>&1; then curl -fsS --max-time 10 http://localhost:3000/healthz >/dev/null || { show_failure; fail "Services are healthy but http://localhost:3000 did not answer."; }; fi
  URL="http://localhost:3000"; [ "$USE_HTTPS" = "yes" ] && URL="https://localhost:3443  (self-signed certificate: the browser warns once; choose Advanced, then Continue)"
  printf '\nSecurePay Core is running.\n  Web app : %s\n  Monitor : http://localhost:3001  (Grafana, user admin, password is GRAFANA_ADMIN_PASSWORD in .env)\n  Mail    : http://localhost:8025  (Mailpit: every email the platform sends lands here, nothing is delivered outside)\n  Admin   : %s  (password is AUTH_BOOTSTRAP_ADMIN_PASSWORD in .env; you must change it at first sign-in)\n  Stop    : ./stop-all.sh  (keeps your data)    Reset: ./reset-environment.sh  (deletes ALL data)\n' "$URL" "$(get AUTH_BOOTSTRAP_ADMIN_USERNAME)"
}

case "$CMD" in
  up) start cache ;;
  rebuild) start nocache ;;
  stop) prereqs; use_compose_files yes; step "Stopping containers (your data is kept)"; docker compose down; echo "Stopped." ;;
  reset)
    prereqs; use_compose_files yes
    echo "This DELETES every database (users, balances, ledger, payments) and Kafka data."
    if [ "$FORCE" != "--force" ]; then read -r -p "Type RESET to continue: " answer; [ "$answer" = "RESET" ] || { echo "Cancelled. Nothing was deleted."; exit 0; }; fi
    docker compose down -v --remove-orphans
    if [ "$(get MYSQL_ROOT_PASSWORD)" = "securepay" ]; then
      sed -i.bak "s/^MYSQL_ROOT_PASSWORD=.*/MYSQL_ROOT_PASSWORD=$(secret 32)/" "$ENV_FILE" && rm -f "$ENV_FILE.bak"
      echo "Replaced the legacy root password with a random one."
    fi
    echo "Environment reset. Run ./build-and-run.sh to start fresh." ;;
  *) fail "Unknown command '$CMD'. Use: up | stop | rebuild | reset" ;;
esac

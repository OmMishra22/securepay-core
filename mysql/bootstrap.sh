#!/bin/bash
# Creates one least-privilege MySQL user per service, each limited to its own database.
# Runs on every start (idempotent) so it also works on a data volume that already exists.
set -euo pipefail

: "${MYSQL_HOST:?}" "${MYSQL_ROOT_PASSWORD:?}"

root() { mysql -h"$MYSQL_HOST" -uroot -p"$MYSQL_ROOT_PASSWORD" "$@"; }

for attempt in $(seq 1 30); do
  if root -e 'SELECT 1' >/dev/null 2>&1; then break; fi
  if [ "$attempt" = 30 ]; then
    echo "db-init: cannot sign in to MySQL as root. If the data volume was created with a different root password," >&2
    echo "db-init: restore the original .env, or run reset-environment to start with a fresh database." >&2
    exit 1
  fi
  sleep 2
done

provision() {
  local db="$1" user="$2" password="$3"
  # Passwords are interpolated into SQL, so only plain alphanumerics are accepted.
  if ! [[ "$password" =~ ^[A-Za-z0-9]{16,}$ ]]; then
    echo "db-init: password for $user must be at least 16 letters/digits (re-run build-and-run to regenerate .env)" >&2
    exit 1
  fi
  root <<SQL
CREATE DATABASE IF NOT EXISTS \`$db\`;
CREATE USER IF NOT EXISTS '$user'@'%' IDENTIFIED BY '$password';
ALTER USER '$user'@'%' IDENTIFIED BY '$password';
GRANT ALL PRIVILEGES ON \`$db\`.* TO '$user'@'%';
SQL
  echo "db-init: $user -> $db"
}

provision userdb         sp_user         "${USER_DB_PASSWORD:?}"
provision authdb         sp_auth         "${AUTH_DB_PASSWORD:?}"
provision configdb       sp_config       "${CONFIG_DB_PASSWORD:?}"
provision paymentdb      sp_payment      "${PAYMENT_DB_PASSWORD:?}"
provision ledgerdb       sp_ledger       "${LEDGER_DB_PASSWORD:?}"
provision notificationdb sp_notification "${NOTIFICATION_DB_PASSWORD:?}"
root -e 'FLUSH PRIVILEGES'
echo "db-init: done"

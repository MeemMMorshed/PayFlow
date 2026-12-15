#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"
if [[ -e .env ]]; then
    printf '%s\n' '.env already exists; leaving it unchanged.'
    exit 0
fi
command -v openssl >/dev/null || { printf '%s\n' 'OpenSSL is required.' >&2; exit 1; }

# Generate the content before creating the file and prevent accidental overwrite.
admin_password="$(openssl rand -hex 24)"
account_password="$(openssl rand -hex 24)"
account_migration_password="$(openssl rand -hex 24)"
ledger_password="$(openssl rand -hex 24)"
ledger_migration_password="$(openssl rand -hex 24)"
umask 077
set -o noclobber
cat > .env <<EOF
POSTGRES_ADMIN_PASSWORD=$admin_password
ACCOUNT_DB_PASSWORD=$account_password
ACCOUNT_DB_MIGRATION_PASSWORD=$account_migration_password
LEDGER_DB_PASSWORD=$ledger_password
LEDGER_DB_MIGRATION_PASSWORD=$ledger_migration_password
POSTGRES_PORT=5432
ACCOUNT_SERVER_PORT=8081
LEDGER_SERVER_PORT=8083
EOF
printf '%s\n' 'Created private .env with generated local credentials.'

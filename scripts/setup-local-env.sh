#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"
existing_env=false
if [[ -e .env ]]; then
    existing_env=true
fi
command -v openssl >/dev/null || { printf '%s\n' 'OpenSSL is required.' >&2; exit 1; }

# Generate the content before creating the file and prevent accidental overwrite.
admin_password="$(openssl rand -hex 24)"
account_password="$(openssl rand -hex 24)"
account_migration_password="$(openssl rand -hex 24)"
ledger_password="$(openssl rand -hex 24)"
ledger_migration_password="$(openssl rand -hex 24)"
umask 077
if [[ "$existing_env" == false ]]; then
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
fi

if ! grep -q '^ACCOUNT_JWT_PRIVATE_KEY=' .env; then
    private_key_file="$(mktemp)"
    public_key_file="$(mktemp)"
    trap 'rm -f "$private_key_file" "$public_key_file"' EXIT
    openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$private_key_file" 2>/dev/null
    openssl pkey -in "$private_key_file" -pubout -out "$public_key_file" 2>/dev/null
    private_key="$(openssl pkcs8 -topk8 -nocrypt -in "$private_key_file" -outform DER | openssl base64 -A)"
    public_key="$(openssl pkey -pubin -in "$public_key_file" -outform DER | openssl base64 -A)"
    printf 'ACCOUNT_JWT_PRIVATE_KEY=%s\nACCOUNT_JWT_PUBLIC_KEY=%s\n' "$private_key" "$public_key" >> .env
    printf '%s\n' 'Added local RSA signing keys to .env.'
fi

#!/usr/bin/env bash
set -euo pipefail

: "${POSTGRES_USER:?Required}"
: "${ACCOUNT_DB_PASSWORD:?Required}"
: "${ACCOUNT_DB_MIGRATION_PASSWORD:?Required}"
: "${LEDGER_DB_PASSWORD:?Required}"
: "${LEDGER_DB_MIGRATION_PASSWORD:?Required}"

# This script runs only on a new PostgreSQL data volume. psql quotes all values
# as SQL literals; passwords never become SQL syntax or shell command arguments.
psql --username "$POSTGRES_USER" --dbname postgres --set ON_ERROR_STOP=1 <<'SQL'
\getenv account_password ACCOUNT_DB_PASSWORD
\getenv account_migration_password ACCOUNT_DB_MIGRATION_PASSWORD
\getenv ledger_password LEDGER_DB_PASSWORD
\getenv ledger_migration_password LEDGER_DB_MIGRATION_PASSWORD

CREATE ROLE payflow_account_migrator LOGIN PASSWORD :'account_migration_password';
CREATE ROLE payflow_account_app LOGIN PASSWORD :'account_password';
CREATE ROLE payflow_ledger_migrator LOGIN PASSWORD :'ledger_migration_password';
CREATE ROLE payflow_ledger_app LOGIN PASSWORD :'ledger_password';

CREATE DATABASE payflow_account OWNER payflow_account_migrator;
REVOKE ALL ON DATABASE payflow_account FROM PUBLIC;
GRANT CONNECT ON DATABASE payflow_account TO payflow_account_app;

CREATE DATABASE payflow_ledger OWNER payflow_ledger_migrator;
REVOKE ALL ON DATABASE payflow_ledger FROM PUBLIC;
GRANT CONNECT ON DATABASE payflow_ledger TO payflow_ledger_app;

\connect payflow_account
REVOKE ALL ON SCHEMA public FROM PUBLIC;

\connect payflow_ledger
REVOKE ALL ON SCHEMA public FROM PUBLIC;
SQL

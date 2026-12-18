CREATE TABLE account.users (
    id uuid PRIMARY KEY,
    normalized_email varchar(254) NOT NULL UNIQUE,
    password_hash varchar(255) NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE account.user_roles (
    user_id uuid NOT NULL REFERENCES account.users(id),
    role varchar(30) NOT NULL CHECK (role IN ('CUSTOMER', 'ADMIN')),
    PRIMARY KEY (user_id, role)
);

CREATE TABLE account.accounts (
    id uuid PRIMARY KEY,
    owner_user_id uuid NOT NULL REFERENCES account.users(id),
    label varchar(80) NOT NULL,
    provisioning_state varchar(24) NOT NULL CHECK (provisioning_state IN ('PENDING_LEDGER', 'ACTIVE', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0
);
CREATE INDEX accounts_owner_created_idx ON account.accounts(owner_user_id, created_at, id);

CREATE TABLE account.refresh_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES account.users(id),
    token_hash char(64) NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX refresh_sessions_user_idx ON account.refresh_sessions(user_id);

GRANT SELECT, INSERT, UPDATE ON account.users TO payflow_account_app;
GRANT SELECT, INSERT, UPDATE ON account.user_roles TO payflow_account_app;
GRANT SELECT, INSERT, UPDATE ON account.accounts TO payflow_account_app;
GRANT SELECT, INSERT, UPDATE ON account.refresh_sessions TO payflow_account_app;

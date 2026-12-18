CREATE TABLE ledger.financial_accounts (
    id uuid PRIMARY KEY,
    owner_user_id uuid,
    currency char(3) NOT NULL CHECK (currency = 'CAD'),
    kind varchar(16) NOT NULL CHECK (kind IN ('CUSTOMER', 'CLEARING')),
    posting_status varchar(16) NOT NULL CHECK (posting_status IN ('INACTIVE', 'ACTIVE', 'CLOSED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT customer_owner_required CHECK ((kind = 'CUSTOMER') = (owner_user_id IS NOT NULL))
);

CREATE TABLE ledger.balances (
    account_id uuid PRIMARY KEY REFERENCES ledger.financial_accounts(id),
    amount_minor bigint NOT NULL DEFAULT 0 CHECK (amount_minor >= 0),
    version bigint NOT NULL DEFAULT 0
);

CREATE TABLE ledger.operation_results (
    operation_id uuid PRIMARY KEY,
    request_fingerprint char(64) NOT NULL,
    operation_type varchar(16) NOT NULL CHECK (operation_type IN ('FUND', 'TRANSFER')),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'REJECTED')),
    journal_id uuid UNIQUE,
    result_code varchar(40),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ledger.journals (
    id uuid PRIMARY KEY,
    operation_id uuid NOT NULL UNIQUE REFERENCES ledger.operation_results(operation_id),
    currency char(3) NOT NULL CHECK (currency = 'CAD'),
    journal_type varchar(16) NOT NULL CHECK (journal_type IN ('FUND', 'TRANSFER')),
    status varchar(12) NOT NULL CHECK (status IN ('DRAFT', 'POSTED')),
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE ledger.operation_results ADD CONSTRAINT operation_journal_fk
    FOREIGN KEY (journal_id) REFERENCES ledger.journals(id);

CREATE TABLE ledger.entries (
    id uuid PRIMARY KEY,
    journal_id uuid NOT NULL REFERENCES ledger.journals(id),
    account_id uuid NOT NULL REFERENCES ledger.financial_accounts(id),
    side varchar(6) NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount_minor bigint NOT NULL CHECK (amount_minor > 0),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX entries_account_history_idx ON ledger.entries(account_id, created_at, id);
CREATE INDEX entries_journal_idx ON ledger.entries(journal_id);

CREATE FUNCTION ledger.reject_posted_entry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT status FROM ledger.journals WHERE id = NEW.journal_id) <> 'DRAFT' THEN
        RAISE EXCEPTION 'Cannot add entries to a posted journal' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER entries_draft_only BEFORE INSERT ON ledger.entries
    FOR EACH ROW EXECUTE FUNCTION ledger.reject_posted_entry();

CREATE FUNCTION ledger.check_completed_journal() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    current_status varchar(12);
    debit_total numeric;
    credit_total numeric;
    entry_count integer;
BEGIN
    SELECT status INTO current_status FROM ledger.journals WHERE id = NEW.id;
    IF current_status <> 'POSTED' THEN
        RAISE EXCEPTION 'Journal must be posted before commit' USING ERRCODE = '23514';
    END IF;
    SELECT count(*), coalesce(sum(amount_minor) FILTER (WHERE side = 'DEBIT'), 0),
           coalesce(sum(amount_minor) FILTER (WHERE side = 'CREDIT'), 0)
    INTO entry_count, debit_total, credit_total
    FROM ledger.entries WHERE journal_id = NEW.id;
    IF entry_count < 2 OR debit_total <> credit_total THEN
        RAISE EXCEPTION 'Posted journal is not balanced' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE CONSTRAINT TRIGGER completed_journal_guard
    AFTER INSERT OR UPDATE OF status ON ledger.journals
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger.check_completed_journal();

INSERT INTO ledger.financial_accounts(id, currency, kind, posting_status)
VALUES ('00000000-0000-0000-0000-000000000001', 'CAD', 'CLEARING', 'ACTIVE');
INSERT INTO ledger.balances(account_id) VALUES ('00000000-0000-0000-0000-000000000001');

GRANT SELECT, INSERT, UPDATE(posting_status) ON ledger.financial_accounts TO payflow_ledger_app;
GRANT SELECT, INSERT, UPDATE(amount_minor, version) ON ledger.balances TO payflow_ledger_app;
GRANT SELECT, INSERT, UPDATE(status, journal_id, result_code) ON ledger.operation_results TO payflow_ledger_app;
GRANT SELECT, INSERT, UPDATE(status) ON ledger.journals TO payflow_ledger_app;
GRANT SELECT, INSERT ON ledger.entries TO payflow_ledger_app;

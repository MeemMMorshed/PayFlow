-- Baseline infrastructure only. Domain tables arrive in a later approved phase.
-- Flyway connects as the migration role; the runtime role cannot perform DDL.
CREATE SCHEMA ledger;
COMMENT ON SCHEMA ledger IS 'PayFlow Ledger Service owned data';
GRANT USAGE ON SCHEMA ledger TO payflow_ledger_app;

-- Future migrations grant only the table permissions their runtime code needs.
-- In particular, runtime credentials receive no access to Flyway history.

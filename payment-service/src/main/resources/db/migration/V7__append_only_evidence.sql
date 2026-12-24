-- The saga history and the reconciliation evidence are append-only: the application only ever inserts. The database now
-- enforces it too, so neither a bug nor someone with a SQL prompt can quietly rewrite what happened.
-- (Same approach as the ledger's journals. TRUNCATE is not covered by triggers; it needs a privilege the service user lacks.)
CREATE TRIGGER trg_saga_events_no_update BEFORE UPDATE ON saga_events
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'saga events are immutable';
CREATE TRIGGER trg_saga_events_no_delete BEFORE DELETE ON saga_events
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'saga events are immutable';
CREATE TRIGGER trg_recon_runs_no_update BEFORE UPDATE ON payment_recon_runs
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation runs are immutable';
CREATE TRIGGER trg_recon_runs_no_delete BEFORE DELETE ON payment_recon_runs
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation runs are immutable';
CREATE TRIGGER trg_recon_findings_no_update BEFORE UPDATE ON payment_recon_findings
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation findings are immutable';
CREATE TRIGGER trg_recon_findings_no_delete BEFORE DELETE ON payment_recon_findings
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation findings are immutable';

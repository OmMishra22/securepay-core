package com.securepay.ledger.reconciliation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Read-only integrity audit of the double-entry ledger, evidence stored append-only.
 * All checks run inside ONE read-only transaction, so under InnoDB REPEATABLE READ they see a single consistent
 * snapshot and postings made while the run is in progress cannot create false discrepancies.
 * It reports; it never repairs. Corrections are made by new compensating journals, never by editing history.
 */
@Service
public class ReconciliationService {
    public static final String UNBALANCED_JOURNAL = "UNBALANCED_JOURNAL";
    public static final String EMPTY_JOURNAL = "EMPTY_JOURNAL";
    public static final String ACCOUNT_BALANCE_DRIFT = "ACCOUNT_BALANCE_DRIFT";
    public static final String NEGATIVE_BALANCE = "NEGATIVE_BALANCE";
    public static final String REVERSAL_MISMATCH = "REVERSAL_MISMATCH";
    public static final String GLOBAL_IMBALANCE = "GLOBAL_IMBALANCE";

    public record Finding(String checkCode, String subjectRef, BigDecimal expected, BigDecimal actual, String detail) {
    }

    public record RunView(Long id, Instant startedAt, Instant finishedAt, String triggeredBy, String status,
                          long journalsChecked, long accountsChecked, BigDecimal totalDebits, BigDecimal totalCredits,
                          int findingCount, List<Finding> findings) {
    }

    private static final String NET = "SUM(CASE e.direction WHEN 'CREDIT' THEN e.amount ELSE -e.amount END)";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final TransactionTemplate write;
    private final int limit;

    public ReconciliationService(JdbcTemplate jdbc, PlatformTransactionManager tm,
                                 @Value("${reconciliation.max-findings-per-check:500}") int limit) {
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(tm);
        this.snapshot.setReadOnly(true);
        this.write = new TransactionTemplate(tm);
        this.limit = limit;
    }

    public RunView run(String triggeredBy) {
        Instant started = Instant.now();
        Collected c = snapshot.execute(status -> collect());
        Instant finished = Instant.now();
        String result = c.findings.isEmpty() ? "OK" : "DISCREPANCIES";
        Long id = write.execute(status -> persist(started, finished, triggeredBy, result, c));
        return new RunView(id, started, finished, triggeredBy, result, c.journals, c.accounts, c.debits, c.credits,
                c.findings.size(), c.findings);
    }

    private record Collected(long journals, long accounts, BigDecimal debits, BigDecimal credits, List<Finding> findings) {
    }

    private Collected collect() {
        List<Finding> f = new ArrayList<>();
        BigDecimal[] totals = jdbc.queryForObject(
                "SELECT COALESCE(SUM(CASE direction WHEN 'DEBIT' THEN amount END),0), "
                        + "COALESCE(SUM(CASE direction WHEN 'CREDIT' THEN amount END),0) FROM journal_entries",
                (rs, i) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)});
        long journals = jdbc.queryForObject("SELECT COUNT(*) FROM journals", Long.class);
        long accounts = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_accounts", Long.class);
        if (totals[0].compareTo(totals[1]) != 0) {
            f.add(new Finding(GLOBAL_IMBALANCE, "LEDGER", totals[0], totals[1], "total debits differ from total credits"));
        }
        jdbc.query("SELECT e.journal_id, " + NET + " AS net FROM journal_entries e GROUP BY e.journal_id "
                        + "HAVING net <> 0 ORDER BY e.journal_id LIMIT ?",
                rs -> { f.add(new Finding(UNBALANCED_JOURNAL, "JOURNAL:" + rs.getLong(1), BigDecimal.ZERO, rs.getBigDecimal(2),
                        "credits minus debits is not zero")); }, limit);
        jdbc.query("SELECT j.id FROM journals j LEFT JOIN journal_entries e ON e.journal_id = j.id "
                        + "WHERE e.id IS NULL ORDER BY j.id LIMIT ?",
                rs -> { f.add(new Finding(EMPTY_JOURNAL, "JOURNAL:" + rs.getLong(1), null, null, "journal has no entries")); }, limit);
        jdbc.query("SELECT a.id, a.balance, COALESCE(" + NET + ", 0) AS computed FROM ledger_accounts a "
                        + "LEFT JOIN journal_entries e ON e.account_id = a.id GROUP BY a.id, a.balance "
                        + "HAVING a.balance <> computed ORDER BY a.id LIMIT ?",
                rs -> { f.add(new Finding(ACCOUNT_BALANCE_DRIFT, "ACCOUNT:" + rs.getLong(1), rs.getBigDecimal(3), rs.getBigDecimal(2),
                        "stored balance differs from the sum of its journal entries (expected = entries)")); }, limit);
        jdbc.query("SELECT id, balance FROM ledger_accounts WHERE allow_negative = FALSE AND balance < 0 ORDER BY id LIMIT ?",
                rs -> { f.add(new Finding(NEGATIVE_BALANCE, "ACCOUNT:" + rs.getLong(1), BigDecimal.ZERO, rs.getBigDecimal(2),
                        "account that may not go negative is negative")); }, limit);
        jdbc.query("SELECT t.rid, t.oid, t.rd, t.od FROM (SELECT r.id AS rid, r.reverses_journal_id AS oid, "
                        + "(SELECT COALESCE(SUM(amount),0) FROM journal_entries WHERE journal_id = r.id AND direction = 'DEBIT') AS rd, "
                        + "(SELECT COALESCE(SUM(amount),0) FROM journal_entries WHERE journal_id = r.reverses_journal_id AND direction = 'DEBIT') AS od "
                        + "FROM journals r WHERE r.reverses_journal_id IS NOT NULL) t WHERE t.rd <> t.od ORDER BY t.rid LIMIT ?",
                rs -> { f.add(new Finding(REVERSAL_MISMATCH, "JOURNAL:" + rs.getLong(1), rs.getBigDecimal(4), rs.getBigDecimal(3),
                        "reversal of journal " + rs.getLong(2) + " moves a different amount than the original")); }, limit);
        return new Collected(journals, accounts, totals[0], totals[1], f);
    }

    private Long persist(Instant started, Instant finished, String by, String status, Collected c) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO reconciliation_runs (started_at, finished_at, triggered_by, status, journals_checked, "
                            + "accounts_checked, total_debits, total_credits, finding_count) VALUES (?,?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setObject(1, java.time.LocalDateTime.ofInstant(started, ZoneOffset.UTC));
            ps.setObject(2, java.time.LocalDateTime.ofInstant(finished, ZoneOffset.UTC));
            ps.setString(3, by);
            ps.setString(4, status);
            ps.setLong(5, c.journals);
            ps.setLong(6, c.accounts);
            ps.setBigDecimal(7, c.debits);
            ps.setBigDecimal(8, c.credits);
            ps.setInt(9, c.findings.size());
            return ps;
        }, keys);
        long id = keys.getKey().longValue();
        for (Finding x : c.findings) {
            jdbc.update("INSERT INTO reconciliation_findings (run_id, check_code, subject_ref, expected, actual, detail) VALUES (?,?,?,?,?,?)",
                    id, x.checkCode(), x.subjectRef(), x.expected(), x.actual(), x.detail());
        }
        return id;
    }

    public List<RunView> recentRuns(int max) {
        return jdbc.query("SELECT * FROM reconciliation_runs ORDER BY id DESC LIMIT ?",
                (rs, i) -> view(rs, List.of()), Math.min(Math.max(max, 1), 100));
    }

    public Optional<RunView> find(long id) {
        List<RunView> rows = jdbc.query("SELECT * FROM reconciliation_runs WHERE id = ?", (rs, i) -> view(rs, null), id);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        List<Finding> findings = jdbc.query("SELECT * FROM reconciliation_findings WHERE run_id = ? ORDER BY id",
                (rs, i) -> new Finding(rs.getString("check_code"), rs.getString("subject_ref"),
                        rs.getBigDecimal("expected"), rs.getBigDecimal("actual"), rs.getString("detail")), id);
        RunView r = rows.get(0);
        return Optional.of(new RunView(r.id(), r.startedAt(), r.finishedAt(), r.triggeredBy(), r.status(), r.journalsChecked(),
                r.accountsChecked(), r.totalDebits(), r.totalCredits(), r.findingCount(), findings));
    }

    private static RunView view(java.sql.ResultSet rs, List<Finding> findings) throws java.sql.SQLException {
        return new RunView(rs.getLong("id"), rs.getObject("started_at", java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject("finished_at", java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC),
                rs.getString("triggered_by"), rs.getString("status"), rs.getLong("journals_checked"), rs.getLong("accounts_checked"),
                rs.getBigDecimal("total_debits"), rs.getBigDecimal("total_credits"), rs.getInt("finding_count"), findings);
    }
}

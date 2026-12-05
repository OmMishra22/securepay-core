package com.securepay.payment.reconciliation;

import com.securepay.payment.model.Transaction;
import com.securepay.payment.reconciliation.PaymentLedgerChecker.Finding;
import com.securepay.payment.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cross-service audit: every recently changed payment is compared with what the ledger actually holds. It reports
 * and stores evidence; it never changes a payment or a journal. A ledger that cannot be asked yields UNVERIFIED
 * payments (status INCOMPLETE), never a false "missing" finding.
 */
@Service
public class PaymentReconciliationService {

    public record RunView(Long id, Instant startedAt, Instant finishedAt, String triggeredBy, String status,
                          int windowHours, int paymentsChecked, int unverified, int findingCount, List<Finding> findings) {
    }

    /** Another run is already executing in this instance. */
    public static class RunInProgressException extends RuntimeException {
        public RunInProgressException() {
            super("A payment reconciliation run is already in progress");
        }
    }

    private final TransactionRepository transactions;
    private final PaymentLedgerChecker checker;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final int windowHours;
    private final long settleSeconds;
    private final long stuckAfterMinutes;
    private final int maxPayments;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public PaymentReconciliationService(TransactionRepository transactions, PaymentLedgerChecker checker, JdbcTemplate jdbc,
                                        PlatformTransactionManager tm,
                                        @Value("${reconciliation.window-hours:24}") int windowHours,
                                        @Value("${reconciliation.settle-seconds:120}") long settleSeconds,
                                        @Value("${reconciliation.stuck-after-minutes:15}") long stuckAfterMinutes,
                                        @Value("${reconciliation.max-payments:500}") int maxPayments) {
        this.transactions = transactions;
        this.checker = checker;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.windowHours = windowHours;
        this.settleSeconds = settleSeconds;
        this.stuckAfterMinutes = stuckAfterMinutes;
        this.maxPayments = maxPayments;
    }

    /** Not @Transactional: ledger calls must not hold a database transaction open. */
    public RunView run(String triggeredBy) {
        if (!running.compareAndSet(false, true)) {
            throw new RunInProgressException();
        }
        try {
            Instant started = Instant.now();
            List<Transaction> batch = transactions.findForReconciliation(started.minus(Duration.ofHours(windowHours)),
                    started.minusSeconds(settleSeconds), PageRequest.of(0, maxPayments));
            List<Finding> findings = new ArrayList<>();
            int unverified = 0;
            for (Transaction t : batch) {
                PaymentLedgerChecker.Result r = checker.check(t, started, Duration.ofMinutes(stuckAfterMinutes));
                findings.addAll(r.findings());
                if (!r.verified()) unverified++;
            }
            final int unverifiedCount = unverified; // lambda below needs an effectively final value
            String status = !findings.isEmpty() ? "DISCREPANCIES" : unverifiedCount > 0 ? "INCOMPLETE" : "OK";
            Instant finished = Instant.now();
            Long id = tx.execute(st -> persist(started, finished, triggeredBy, status, batch.size(), unverifiedCount, findings));
            return new RunView(id, started, finished, triggeredBy, status, windowHours, batch.size(), unverifiedCount, findings.size(), findings);
        } finally {
            running.set(false);
        }
    }

    private Long persist(Instant started, Instant finished, String by, String status, int checked, int unverified, List<Finding> findings) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO payment_recon_runs (started_at, finished_at, triggered_by, status, "
                    + "window_hours, payments_checked, unverified_count, finding_count) VALUES (?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            ps.setObject(1, LocalDateTime.ofInstant(started, ZoneOffset.UTC));
            ps.setObject(2, LocalDateTime.ofInstant(finished, ZoneOffset.UTC));
            ps.setString(3, by);
            ps.setString(4, status);
            ps.setInt(5, windowHours);
            ps.setInt(6, checked);
            ps.setInt(7, unverified);
            ps.setInt(8, findings.size());
            return ps;
        }, keys);
        long id = keys.getKey().longValue();
        for (Finding f : findings) {
            jdbc.update("INSERT INTO payment_recon_findings (run_id, check_code, transaction_id, expected, actual, detail) VALUES (?,?,?,?,?,?)",
                    id, f.checkCode(), f.transactionId(), f.expected(), f.actual(), f.detail());
        }
        return id;
    }

    public List<RunView> recentRuns(int max) {
        return jdbc.query("SELECT * FROM payment_recon_runs ORDER BY id DESC LIMIT ?", (rs, i) -> view(rs, List.of()),
                Math.min(Math.max(max, 1), 100));
    }

    public Optional<RunView> find(long id) {
        List<RunView> rows = jdbc.query("SELECT * FROM payment_recon_runs WHERE id = ?", (rs, i) -> view(rs, List.of()), id);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        List<Finding> findings = jdbc.query("SELECT * FROM payment_recon_findings WHERE run_id = ? ORDER BY id",
                (rs, i) -> new Finding(rs.getString("check_code"), rs.getLong("transaction_id"),
                        rs.getBigDecimal("expected"), rs.getBigDecimal("actual"), rs.getString("detail")), id);
        RunView r = rows.get(0);
        return Optional.of(new RunView(r.id(), r.startedAt(), r.finishedAt(), r.triggeredBy(), r.status(), r.windowHours(),
                r.paymentsChecked(), r.unverified(), r.findingCount(), findings));
    }

    private static RunView view(ResultSet rs, List<Finding> findings) throws SQLException {
        return new RunView(rs.getLong("id"), rs.getObject("started_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                rs.getObject("finished_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString("triggered_by"),
                rs.getString("status"), rs.getInt("window_hours"), rs.getInt("payments_checked"), rs.getInt("unverified_count"),
                rs.getInt("finding_count"), findings);
    }
}

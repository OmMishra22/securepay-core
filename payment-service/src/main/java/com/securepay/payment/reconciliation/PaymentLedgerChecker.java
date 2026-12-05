package com.securepay.payment.reconciliation;

import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.reconciliation.LedgerReader.JournalSummary;
import com.securepay.payment.reconciliation.LedgerReader.LedgerUnavailableException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The rule set: what the ledger must show for a payment in each state. Pure decision logic over two sources of
 * truth, so it can be tested without a database.
 * <ul>
 * <li>COMPLETED: journal PAYMENT:{id} exists, debits = credits = amount, and has NOT been reversed.</li>
 * <li>REVERSED: the journal exists and a reversal REV:PAYMENT:{id} exists for the same amount.</li>
 * <li>FAILED: no journal exists (no money moved).</li>
 * <li>In-flight states that stay unchanged for too long are reported as stuck.</li>
 * </ul>
 */
@Component
public class PaymentLedgerChecker {
    public static final String MISSING_JOURNAL = "MISSING_JOURNAL";
    public static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    public static final String MISSING_REVERSAL = "MISSING_REVERSAL";
    public static final String REVERSED_IN_LEDGER_ONLY = "REVERSED_IN_LEDGER_ONLY";
    public static final String FAILED_BUT_POSTED = "FAILED_BUT_POSTED";
    public static final String STUCK_PAYMENT = "STUCK_PAYMENT";

    public record Finding(String checkCode, Long transactionId, BigDecimal expected, BigDecimal actual, String detail) {
    }

    /** @param verified false when the ledger could not be asked, so no conclusion was reached */
    public record Result(List<Finding> findings, boolean verified) {
    }

    private final LedgerReader ledger;

    public PaymentLedgerChecker(LedgerReader ledger) {
        this.ledger = ledger;
    }

    public Result check(Transaction t, Instant now, Duration stuckAfter) {
        List<Finding> out = new ArrayList<>();
        TransactionState s = t.getState();
        try {
            switch (s) {
                case COMPLETED -> {
                    Optional<JournalSummary> j = ledger.byReference("PAYMENT:" + t.getId());
                    if (j.isEmpty()) {
                        out.add(new Finding(MISSING_JOURNAL, t.getId(), t.getAmount(), null, "payment is COMPLETED but the ledger has no journal"));
                    } else {
                        amount(out, t, j.get(), "posting");
                        if (ledger.byReference("REV:PAYMENT:" + t.getId()).isPresent()) {
                            out.add(new Finding(REVERSED_IN_LEDGER_ONLY, t.getId(), null, null, "ledger shows a reversal but the payment is still COMPLETED"));
                        }
                    }
                }
                case REVERSED -> {
                    Optional<JournalSummary> j = ledger.byReference("PAYMENT:" + t.getId());
                    Optional<JournalSummary> r = ledger.byReference("REV:PAYMENT:" + t.getId());
                    if (j.isEmpty()) {
                        out.add(new Finding(MISSING_JOURNAL, t.getId(), t.getAmount(), null, "payment is REVERSED but the ledger has no original journal"));
                    } else {
                        amount(out, t, j.get(), "posting");
                    }
                    if (r.isEmpty()) {
                        out.add(new Finding(MISSING_REVERSAL, t.getId(), t.getAmount(), null, "payment is REVERSED but the ledger has no reversal journal"));
                    } else {
                        amount(out, t, r.get(), "reversal");
                    }
                }
                case FAILED -> ledger.byReference("PAYMENT:" + t.getId()).ifPresent(j ->
                        out.add(new Finding(FAILED_BUT_POSTED, t.getId(), BigDecimal.ZERO, j.debits(),
                                "payment is FAILED but the ledger holds a posted journal: money may have moved")));
                default -> {
                    if (t.getUpdatedAt() != null && t.getUpdatedAt().isBefore(now.minus(stuckAfter))) {
                        out.add(new Finding(STUCK_PAYMENT, t.getId(), null, null,
                                "state " + s + " unchanged since " + t.getUpdatedAt()));
                    }
                }
            }
        } catch (LedgerUnavailableException e) {
            return new Result(List.of(), false);
        }
        return new Result(out, true);
    }

    private static void amount(List<Finding> out, Transaction t, JournalSummary j, String what) {
        if (j.debits().compareTo(t.getAmount()) != 0 || j.credits().compareTo(t.getAmount()) != 0) {
            out.add(new Finding(AMOUNT_MISMATCH, t.getId(), t.getAmount(), j.debits(),
                    what + " journal " + j.id() + " debits " + j.debits().toPlainString() + " / credits " + j.credits().toPlainString()));
        }
    }
}

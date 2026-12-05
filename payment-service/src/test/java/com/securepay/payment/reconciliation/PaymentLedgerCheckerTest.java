package com.securepay.payment.reconciliation;

import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.reconciliation.LedgerReader.JournalSummary;
import com.securepay.payment.reconciliation.LedgerReader.LedgerUnavailableException;
import com.securepay.payment.reconciliation.PaymentLedgerChecker.Result;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentLedgerCheckerTest {
    private final LedgerReader ledger = mock(LedgerReader.class);
    private final PaymentLedgerChecker checker = new PaymentLedgerChecker(ledger);
    private final Instant now = Instant.now();

    private Transaction txn(TransactionState state, String amount, Instant updatedAt) {
        Transaction t = new Transaction(1L, 2L, new BigDecimal(amount), "k");
        t.setState(state);
        t.setUpdatedAt(updatedAt);
        return t;
    }

    private static Optional<JournalSummary> journal(String debits, String credits) {
        return Optional.of(new JournalSummary(9L, "ref", new BigDecimal(debits), new BigDecimal(credits)));
    }

    private Result check(Transaction t) {
        return checker.check(t, now, Duration.ofMinutes(15));
    }

    private void stub(Transaction t, Optional<JournalSummary> posting, Optional<JournalSummary> reversal) {
        when(ledger.byReference("PAYMENT:" + t.getId())).thenReturn(posting);
        when(ledger.byReference("REV:PAYMENT:" + t.getId())).thenReturn(reversal);
    }

    @Test
    void completedPaymentMatchingTheLedgerIsClean() {
        Transaction t = txn(TransactionState.COMPLETED, "25.50", now);
        stub(t, journal("25.5000", "25.5000"), Optional.empty());
        Result r = check(t);
        assertThat(r.verified()).isTrue();
        assertThat(r.findings()).isEmpty();
    }

    @Test
    void completedWithoutJournalIsFlagged() {
        Transaction t = txn(TransactionState.COMPLETED, "10", now);
        stub(t, Optional.empty(), Optional.empty());
        assertThat(check(t).findings()).extracting(PaymentLedgerChecker.Finding::checkCode).containsExactly("MISSING_JOURNAL");
    }

    @Test
    void completedWithDifferentAmountIsFlagged() {
        Transaction t = txn(TransactionState.COMPLETED, "10", now);
        stub(t, journal("9.0000", "9.0000"), Optional.empty());
        assertThat(check(t).findings()).extracting(PaymentLedgerChecker.Finding::checkCode).containsExactly("AMOUNT_MISMATCH");
    }

    @Test
    void completedButReversedInLedgerIsFlagged() {
        Transaction t = txn(TransactionState.COMPLETED, "10", now);
        stub(t, journal("10", "10"), journal("10", "10"));
        assertThat(check(t).findings()).extracting(PaymentLedgerChecker.Finding::checkCode).containsExactly("REVERSED_IN_LEDGER_ONLY");
    }

    @Test
    void reversedPaymentNeedsBothJournals() {
        Transaction ok = txn(TransactionState.REVERSED, "10", now);
        stub(ok, journal("10", "10"), journal("10", "10"));
        assertThat(check(ok).findings()).isEmpty();

        Transaction noReversal = txn(TransactionState.REVERSED, "10", now);
        noReversal.setId(2L);
        stub(noReversal, journal("10", "10"), Optional.empty());
        assertThat(check(noReversal).findings()).extracting(PaymentLedgerChecker.Finding::checkCode).containsExactly("MISSING_REVERSAL");
    }

    @Test
    void failedPaymentWithAJournalIsTheMostSeriousFinding() {
        Transaction t = txn(TransactionState.FAILED, "10", now);
        stub(t, journal("10", "10"), Optional.empty());
        assertThat(check(t).findings()).extracting(PaymentLedgerChecker.Finding::checkCode).containsExactly("FAILED_BUT_POSTED");
    }

    @Test
    void failedPaymentWithoutJournalIsClean() {
        Transaction t = txn(TransactionState.FAILED, "10", now);
        stub(t, Optional.empty(), Optional.empty());
        assertThat(check(t).findings()).isEmpty();
    }

    @Test
    void inFlightPaymentsAreStuckOnlyAfterTheThreshold() {
        assertThat(check(txn(TransactionState.POSTING, "10", now.minusSeconds(60))).findings()).isEmpty();
        assertThat(check(txn(TransactionState.MANUAL_REVIEW, "10", now.minus(Duration.ofHours(2)))).findings())
                .extracting(PaymentLedgerChecker.Finding::checkCode).containsExactly("STUCK_PAYMENT");
    }

    @Test
    void unreachableLedgerMeansUnverifiedNeverMissing() {
        Transaction t = txn(TransactionState.COMPLETED, "10", now);
        when(ledger.byReference("PAYMENT:" + t.getId())).thenThrow(new LedgerUnavailableException("timeout", null));
        Result r = check(t);
        assertThat(r.verified()).isFalse();
        assertThat(r.findings()).isEmpty();
    }
}

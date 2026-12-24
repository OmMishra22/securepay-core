package com.securepay.payment.reconciliation;

import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.reconciliation.LedgerReader.JournalSummary;
import com.securepay.payment.reconciliation.LedgerReader.LedgerUnavailableException;
import com.securepay.payment.reconciliation.PaymentReconciliationService.RunView;
import com.securepay.payment.repository.TransactionRepository;
import com.securepay.payment.service.PaymentPolicy;
import com.securepay.payment.service.PolicyProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/** Real MySQL for the payments side, mocked ledger answers: runs are stored with their evidence and the window is honoured. */
@Testcontainers
@SpringBootTest(properties = {"saga.recovery.enabled=false", "outbox.enabled=false", "reconciliation.schedule.enabled=false",
        "INTERNAL_SECRET=test-secret", "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw"})
class PaymentReconciliationIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0").withCommand("mysqld", "--log-bin-trust-function-creators=1");   // lets the non-SUPER test user create the immutability triggers

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @MockBean RestTemplate rest;
    @MockBean PolicyProvider policy;
    @MockBean LedgerReader ledger;
    @Autowired TransactionRepository transactions;
    @Autowired PaymentReconciliationService service;

    @BeforeEach
    void clean() {
        reset(ledger);
        when(policy.current()).thenReturn(new PaymentPolicy(true, new BigDecimal("0.01"), new BigDecimal("100000")));
        transactions.deleteAll();
    }

    private Transaction payment(TransactionState state, String amount, Instant updatedAt) {
        Transaction t = new Transaction(1L, 2L, new BigDecimal(amount), "k-" + UUID.randomUUID());
        t.setState(state);
        t.setCreatedAt(updatedAt);
        t.setUpdatedAt(updatedAt);
        return transactions.save(t);
    }

    private static Optional<JournalSummary> journal(String amount) {
        BigDecimal a = new BigDecimal(amount);
        return Optional.of(new JournalSummary(5L, "ref", a, a));
    }

    @Test
    void consistentPaymentsGiveACleanStoredRun() {
        Instant old = Instant.now().minusSeconds(600);
        Transaction t = payment(TransactionState.COMPLETED, "10.00", old);
        when(ledger.byReference("PAYMENT:" + t.getId())).thenReturn(journal("10.00"));
        when(ledger.byReference("REV:PAYMENT:" + t.getId())).thenReturn(Optional.empty());

        RunView run = service.run("tester");

        assertThat(run.status()).isEqualTo("OK");
        assertThat(run.paymentsChecked()).isEqualTo(1);
        RunView stored = service.find(run.id()).orElseThrow();
        assertThat(stored.triggeredBy()).isEqualTo("tester");
        assertThat(stored.status()).isEqualTo("OK");
    }

    @Test
    void discrepanciesAreStoredWithEvidence() {
        Instant old = Instant.now().minusSeconds(600);
        Transaction missing = payment(TransactionState.COMPLETED, "10.00", old);
        Transaction ghost = payment(TransactionState.FAILED, "7.00", old);
        when(ledger.byReference("PAYMENT:" + missing.getId())).thenReturn(Optional.empty());
        when(ledger.byReference("PAYMENT:" + ghost.getId())).thenReturn(journal("7.00"));

        RunView run = service.run("tester");

        assertThat(run.status()).isEqualTo("DISCREPANCIES");
        RunView stored = service.find(run.id()).orElseThrow();
        assertThat(stored.findings()).extracting(f -> f.checkCode() + ":" + f.transactionId())
                .containsExactlyInAnyOrder("MISSING_JOURNAL:" + missing.getId(), "FAILED_BUT_POSTED:" + ghost.getId());
        assertThat(service.recentRuns(5)).extracting(RunView::id).contains(run.id());
    }

    @Test
    void unreachableLedgerGivesIncompleteNotDiscrepancy() {
        Instant old = Instant.now().minusSeconds(600);
        payment(TransactionState.COMPLETED, "10.00", old);
        when(ledger.byReference(anyString())).thenThrow(new LedgerUnavailableException("down", null));

        RunView run = service.run("tester");

        assertThat(run.status()).isEqualTo("INCOMPLETE");
        assertThat(run.unverified()).isEqualTo(1);
        assertThat(run.findingCount()).isZero();
    }

    @Test
    void paymentsStillSettlingAreLeftAlone() {
        payment(TransactionState.POSTING, "10.00", Instant.now()); // touched seconds ago: in flight
        RunView run = service.run("tester");
        assertThat(run.paymentsChecked()).isZero();
        assertThat(run.status()).isEqualTo("OK");
    }
}

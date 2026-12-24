package com.securepay.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.securepay.payment.model.Transaction;
import com.securepay.payment.repository.TransactionRepository;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The database itself refuses to change or remove the saga history and the reconciliation evidence. */
@Testcontainers
@SpringBootTest(properties = {"saga.recovery.enabled=false", "outbox.enabled=false", "reconciliation.schedule.enabled=false",
        "INTERNAL_SECRET=test-secret", "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw"})
class PaymentEvidenceImmutabilityIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0").withCommand("mysqld", "--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionRepository transactions;

    @Test
    void sagaEventsCanBeAddedButNeverChangedOrDeleted() {
        Transaction t = transactions.save(new Transaction(1L, 2L, new BigDecimal("10.00"), "k-" + UUID.randomUUID()));
        jdbc.update("insert into saga_events (transaction_id, from_state, to_state, step, created_at) values (?, null, 'PENDING', 'TEST', now(6))", t.getId());

        assertThatThrownBy(() -> jdbc.update("update saga_events set step = 'TAMPERED' where transaction_id = ?", t.getId()))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from saga_events where transaction_id = ?", t.getId()))
                .hasMessageContaining("immutable");
        assertThat(jdbc.queryForObject("select step from saga_events where transaction_id = ?", String.class, t.getId())).isEqualTo("TEST");
    }

    @Test
    void reconciliationRunsAndFindingsAreAppendOnly() {
        jdbc.update("insert into payment_recon_runs (started_at, finished_at, triggered_by, status, window_hours, payments_checked, unverified_count, finding_count) "
                + "values (now(6), now(6), 'test', 'OK', 24, 0, 0, 0)");
        assertThatThrownBy(() -> jdbc.update("update payment_recon_runs set status = 'DISCREPANCIES'")).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from payment_recon_runs")).hasMessageContaining("immutable");
        Long runId = jdbc.queryForObject("select max(id) from payment_recon_runs", Long.class);
        jdbc.update("insert into payment_recon_findings (run_id, check_code, transaction_id) values (?, 'TEST', 1)", runId);
        assertThatThrownBy(() -> jdbc.update("update payment_recon_findings set check_code = 'X'")).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from payment_recon_findings")).hasMessageContaining("immutable");
    }
}

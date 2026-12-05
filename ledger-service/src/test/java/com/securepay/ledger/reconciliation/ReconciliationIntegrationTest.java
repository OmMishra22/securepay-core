package com.securepay.ledger.reconciliation;

import com.securepay.ledger.model.Account;
import com.securepay.ledger.model.AccountType;
import com.securepay.ledger.posting.Direction;
import com.securepay.ledger.posting.PostingLine;
import com.securepay.ledger.reconciliation.ReconciliationService.RunView;
import com.securepay.ledger.service.AccountService;
import com.securepay.ledger.service.PostingService;
import com.securepay.ledger.service.PostingService.PostCommand;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One database, deliberate corruption in sequence: the audit must stay green on healthy data and catch each fault. */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@SpringBootTest(properties = {"INTERNAL_SECRET=test-secret", "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw",
        "reconciliation.schedule.enabled=false"})
class ReconciliationIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withCommand("mysqld", "--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired ReconciliationService recon;
    @Autowired PostingService posting;
    @Autowired AccountService accounts;
    @Autowired JdbcTemplate jdbc;

    private PostCommand transfer(Account from, Account to, String amount, Long reverses) {
        BigDecimal a = new BigDecimal(amount);
        return new PostCommand("R-" + UUID.randomUUID(), reverses == null ? "TRANSFER" : "REVERSAL", "INR", null,
                List.of(new PostingLine(from.getId(), Direction.DEBIT, a), new PostingLine(to.getId(), Direction.CREDIT, a)), reverses);
    }

    private static boolean has(RunView r, String code) {
        return r.findings().stream().anyMatch(f -> f.checkCode().equals(code));
    }

    @Test
    @Order(1)
    void healthyLedgerReconcilesCleanAndRunIsStored() {
        Account treasury = accounts.open("SYSTEM:R-" + UUID.randomUUID(), "INR", AccountType.SYSTEM);
        Account a = accounts.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
        Account b = accounts.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
        posting.post(transfer(treasury, a, "100.00", null));
        posting.post(transfer(a, b, "30.25", null));

        RunView run = recon.run("tester");

        assertThat(run.status()).isEqualTo("OK");
        assertThat(run.findings()).isEmpty();
        assertThat(run.totalDebits()).isEqualByComparingTo(run.totalCredits());
        assertThat(run.journalsChecked()).isGreaterThanOrEqualTo(2);
        assertThat(recon.find(run.id())).isPresent();
        assertThat(recon.recentRuns(5)).extracting(RunView::id).contains(run.id());
    }

    @Test
    @Order(2)
    void correctReversalIsNotFlagged() {
        Account treasury = accounts.open("SYSTEM:R-" + UUID.randomUUID(), "INR", AccountType.SYSTEM);
        Account a = accounts.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
        var original = posting.post(transfer(treasury, a, "40.00", null));
        posting.post(transfer(a, treasury, "40.00", original.id()));
        assertThat(recon.run("tester").findings()).isEmpty();
    }

    @Test
    @Order(3)
    void storedRunsCannotBeAltered() {
        RunView run = recon.run("tester");
        assertThatThrownBy(() -> jdbc.update("UPDATE reconciliation_runs SET status = 'OK' WHERE id = ?", run.id()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM reconciliation_runs WHERE id = ?", run.id()))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @Order(4)
    void balanceDriftIsDetected() {
        Account a = accounts.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
        jdbc.update("UPDATE ledger_accounts SET balance = balance + 5 WHERE id = ?", a.getId());

        RunView run = recon.run("tester");

        assertThat(run.status()).isEqualTo("DISCREPANCIES");
        assertThat(run.findings()).anyMatch(f -> f.checkCode().equals("ACCOUNT_BALANCE_DRIFT")
                && f.subjectRef().equals("ACCOUNT:" + a.getId())
                && f.expected().compareTo(BigDecimal.ZERO) == 0 && f.actual().compareTo(new BigDecimal("5")) == 0);
        assertThat(recon.find(run.id()).orElseThrow().findings()).hasSameSizeAs(run.findings()); // evidence persisted
    }

    @Test
    @Order(5)
    void unbalancedAndEmptyJournalsAreDetected() {
        Account a = accounts.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
        String ref = "BROKEN-" + UUID.randomUUID();
        jdbc.update("INSERT INTO journals (reference, request_fingerprint, journal_type, currency) VALUES (?, REPEAT('a',64), 'TRANSFER', 'INR')", ref + "-lone");
        jdbc.update("INSERT INTO journals (reference, request_fingerprint, journal_type, currency) VALUES (?, REPEAT('b',64), 'TRANSFER', 'INR')", ref);
        Long id = jdbc.queryForObject("SELECT id FROM journals WHERE reference = ?", Long.class, ref);
        jdbc.update("INSERT INTO journal_entries (journal_id, account_id, direction, amount) VALUES (?, ?, 'CREDIT', 7.0000)", id, a.getId());

        RunView run = recon.run("tester");

        assertThat(has(run, "UNBALANCED_JOURNAL")).isTrue();
        assertThat(has(run, "EMPTY_JOURNAL")).isTrue();
        assertThat(has(run, "GLOBAL_IMBALANCE")).isTrue();
    }

    @Test
    @Order(6)
    void negativeBalanceAndReversalMismatchAreDetected() {
        Account a = accounts.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
        Account t = accounts.open("SYSTEM:R-" + UUID.randomUUID(), "INR", AccountType.SYSTEM);
        var original = posting.post(transfer(t, a, "10.00", null));
        // a "reversal" that moves a different amount, written straight into the tables
        jdbc.update("INSERT INTO journals (reference, request_fingerprint, journal_type, currency, reverses_journal_id) VALUES (?, REPEAT('c',64), 'REVERSAL', 'INR', ?)",
                "BADREV-" + UUID.randomUUID(), original.id());
        // negative balance on a non-negative account (CHECK is bypassed by dropping and re-adding is not possible; use a system-off flag)
        jdbc.execute("ALTER TABLE ledger_accounts DROP CHECK ck_account_balance");
        jdbc.update("UPDATE ledger_accounts SET balance = -1 WHERE id = ?", a.getId());

        RunView run = recon.run("tester");

        assertThat(has(run, "NEGATIVE_BALANCE")).isTrue();
        assertThat(has(run, "REVERSAL_MISMATCH")).isTrue();
    }
}

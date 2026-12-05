package com.securepay.ledger.service;

import com.securepay.ledger.dto.JournalView;
import com.securepay.ledger.exception.ConflictException;
import com.securepay.ledger.exception.InsufficientFundsException;
import com.securepay.ledger.exception.ValidationException;
import com.securepay.ledger.model.Account;
import com.securepay.ledger.model.AccountType;
import com.securepay.ledger.posting.Direction;
import com.securepay.ledger.posting.PostingLine;
import com.securepay.ledger.repository.AccountRepository;
import com.securepay.ledger.repository.JournalEntryRepository;
import com.securepay.ledger.service.PostingService.PostCommand;
import org.junit.jupiter.api.Test;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Requires Docker (Testcontainers MySQL 8). Exercises real row locks, constraints and triggers. */
@Testcontainers
@SpringBootTest(properties = {"INTERNAL_SECRET=test-secret", "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw", "reconciliation.schedule.enabled=false"})
class PostingServiceIntegrationTest {

    @Container
    // MySQL 8 enables binary logging by default, and then CREATE TRIGGER needs SUPER unless the server trusts
    // function creators (error 1419). The Testcontainers user is not SUPER. Our triggers are deterministic
    // (SIGNAL only), so this is safe; the same flag is set in docker-compose for least-privilege DB users.
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withCommand("mysqld", "--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired PostingService posting;
    @Autowired AccountService accountService;
    @Autowired AccountRepository accounts;
    @Autowired JournalEntryRepository entries;
    @Autowired JdbcTemplate jdbc;

    private Account customer() {
        return accountService.open("USER:" + UUID.randomUUID(), "INR", AccountType.CUSTOMER);
    }

    private Account treasury() {
        return accountService.open("SYSTEM:TEST-" + UUID.randomUUID(), "INR", AccountType.SYSTEM);
    }

    private PostCommand transfer(String ref, Account from, Account to, String amount) {
        BigDecimal a = new BigDecimal(amount);
        return new PostCommand(ref, "TRANSFER", "INR", null,
                List.of(new PostingLine(from.getId(), Direction.DEBIT, a), new PostingLine(to.getId(), Direction.CREDIT, a)), null);
    }

    private Account funded(String amount) {
        Account t = treasury();
        Account c = customer();
        posting.post(transfer("FUND-" + UUID.randomUUID(), t, c, amount));
        return c;
    }

    private BigDecimal balance(Account a) {
        return accounts.findById(a.getId()).orElseThrow().getBalance();
    }

    @Test
    void balancedTransferMovesMoneyExactly() {
        Account a = funded("100.10");
        Account b = customer();
        posting.post(transfer("T-" + UUID.randomUUID(), a, b, "0.10"));
        assertThat(balance(a)).isEqualByComparingTo("100.00");
        assertThat(balance(b)).isEqualByComparingTo("0.10");
    }

    @Test
    void unbalancedJournalIsRejectedAndChangesNothing() {
        Account a = funded("50");
        Account b = customer();
        PostCommand bad = new PostCommand("BAD-" + UUID.randomUUID(), "TRANSFER", "INR", null,
                List.of(new PostingLine(a.getId(), Direction.DEBIT, new BigDecimal("10")),
                        new PostingLine(b.getId(), Direction.CREDIT, new BigDecimal("9"))), null);
        assertThatThrownBy(() -> posting.post(bad)).isInstanceOf(ValidationException.class);
        assertThat(balance(a)).isEqualByComparingTo("50");
        assertThat(balance(b)).isEqualByComparingTo("0");
    }

    @Test
    void overdraftIsRejected() {
        Account a = funded("10");
        assertThatThrownBy(() -> posting.post(transfer("OD-" + UUID.randomUUID(), a, customer(), "10.01")))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(balance(a)).isEqualByComparingTo("10");
    }

    @Test
    void concurrentSpendingNeverOverdrawsAndTotalsBalance() throws Exception {
        Account payer = funded("100");
        Account payee = customer();
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String ref = "CONC-" + UUID.randomUUID();
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    posting.post(transfer(ref, payer, payee, "10"));
                    ok.incrementAndGet();
                } catch (InsufficientFundsException e) {
                    insufficient.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(ok.get()).isEqualTo(10);
        assertThat(insufficient.get()).isEqualTo(10);
        assertThat(balance(payer)).isEqualByComparingTo("0");
        assertThat(balance(payee)).isEqualByComparingTo("100");
        // projection must equal the sum of immutable entries
        assertThat(entries.sumSigned(payer.getId())).isEqualByComparingTo(balance(payer));
        assertThat(entries.sumSigned(payee.getId())).isEqualByComparingTo(balance(payee));
    }

    @Test
    void concurrentDuplicateReferenceHasExactlyOneEffect() throws Exception {
        Account payer = funded("100");
        Account payee = customer();
        String ref = "DUP-" + UUID.randomUUID();
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<JournalView>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return posting.post(transfer(ref, payer, payee, "30"));
            }));
        }
        start.countDown();
        long distinctJournals = futures.stream().map(f -> {
            try { return f.get(60, TimeUnit.SECONDS).id(); } catch (Exception e) { throw new AssertionError(e); }
        }).distinct().count();
        pool.shutdown();

        assertThat(distinctJournals).isEqualTo(1);
        assertThat(balance(payer)).isEqualByComparingTo("70");
        assertThat(balance(payee)).isEqualByComparingTo("30");
    }

    @Test
    void sameReferenceWithDifferentPayloadIsAConflict() {
        Account a = funded("100");
        Account b = customer();
        String ref = "MIS-" + UUID.randomUUID();
        posting.post(transfer(ref, a, b, "10"));
        assertThatThrownBy(() -> posting.post(transfer(ref, a, b, "11"))).isInstanceOf(ConflictException.class);
        assertThat(balance(a)).isEqualByComparingTo("90");
    }

    @Test
    void reversalRestoresBalancesOnceAndIsIdempotent() {
        Account a = funded("100");
        Account b = customer();
        JournalView original = posting.post(transfer("REVT-" + UUID.randomUUID(), a, b, "40"));

        JournalView rev = posting.reverse(original.id(), "customer request");
        assertThat(rev.reversesJournalId()).isEqualTo(original.id());
        assertThat(balance(a)).isEqualByComparingTo("100");
        assertThat(balance(b)).isEqualByComparingTo("0");

        JournalView again = posting.reverse(original.id(), "customer request");
        assertThat(again.id()).isEqualTo(rev.id());
        assertThat(again.replayed()).isTrue();
        assertThat(balance(a)).isEqualByComparingTo("100");

        assertThatThrownBy(() -> posting.reverse(rev.id(), null)).isInstanceOf(ConflictException.class);
    }

    @Test
    void journalEntriesAreImmutableAtDatabaseLevel() {
        Account a = funded("5");
        assertThat(a.getId()).isNotNull();
        assertThatThrownBy(() -> jdbc.update("UPDATE journal_entries SET amount = 999 WHERE account_id = ?", a.getId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM journal_entries WHERE account_id = ?", a.getId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE journals SET description = 'x'"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void wholeLedgerAlwaysSumsToZero() {
        funded("12.34");
        funded("0.01");
        BigDecimal total = jdbc.queryForObject("SELECT COALESCE(SUM(balance),0) FROM ledger_accounts", BigDecimal.class);
        assertThat(total).isEqualByComparingTo("0");
    }
}

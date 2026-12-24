package com.securepay.payment;

import com.securepay.payment.exception.ForbiddenOperationException;
import com.securepay.payment.exception.InvalidStateException;
import com.securepay.payment.model.ApprovalRequest;
import com.securepay.payment.model.ApprovalStatus;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.repository.ApprovalRequestRepository;
import com.securepay.payment.repository.TransactionRepository;
import com.securepay.payment.service.ApprovalService;
import com.securepay.payment.service.SagaStore;
import com.securepay.payment.service.TransactionSagaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Real MySQL: the database itself guarantees one decision, no self-approval and one pending request per payment. */
@Testcontainers
@SpringBootTest(properties = {"saga.recovery.enabled=false", "reconciliation.schedule.enabled=false", "outbox.enabled=false", "INTERNAL_SECRET=test-secret",
        "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw"})
class ApprovalIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0").withCommand("mysqld", "--log-bin-trust-function-creators=1");   // lets the non-SUPER test user create the immutability triggers

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @MockBean RestTemplate rest;
    @MockBean com.securepay.payment.service.PolicyProvider policy;
    @Autowired ApprovalService service;
    @Autowired ApprovalRequestRepository approvals;
    @Autowired TransactionRepository transactions;
    @Autowired SagaStore store;
    @Autowired TransactionSagaService saga;

    private static org.mockito.ArgumentMatcher<URI> path(String p) {
        return uri -> uri != null && uri.getPath().equals(p);
    }

    @BeforeEach
    void ledgerAcceptsReversals() {
        reset(rest);
        when(rest.exchange(argThat(path("/ledger/journals/by-reference/PAYMENT:1")), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(TransactionSagaService.LedgerJournal.class)))
                .thenReturn(ResponseEntity.ok(new TransactionSagaService.LedgerJournal(77L)));
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(TransactionSagaService.LedgerJournal.class)))
                .thenReturn(ResponseEntity.ok(new TransactionSagaService.LedgerJournal(77L)));
    }

    private Long completedPayment() {
        Transaction t = new Transaction(1L, 2L, new BigDecimal("10"), "appr-" + UUID.randomUUID());
        t.setState(TransactionState.COMPLETED);
        return store.create(t).getId();
    }

    @Test
    void secondPendingRequestForTheSamePaymentIsRejectedByTheDatabase() {
        Long txn = completedPayment();
        service.requestReversal(txn, "dispute", "7", "maker");
        assertThatThrownBy(() -> service.requestReversal(txn, "again", "9", "other"))
                .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void selfApprovalIsRefusedAndTheRequestStaysPending() {
        Long txn = completedPayment();
        ApprovalRequest r = service.requestReversal(txn, "dispute", "7", "maker");
        assertThatThrownBy(() -> service.approve(r.getId(), "7", "maker", null)).isInstanceOf(ForbiddenOperationException.class);
        assertThat(approvals.findById(r.getId()).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(transactions.findById(txn).orElseThrow().getState()).isEqualTo(TransactionState.COMPLETED);
    }

    @Test
    void concurrentApproversProduceExactlyOneDecisionAndOneReversal() throws Exception {
        Long txn = completedPayment();
        ApprovalRequest r = service.requestReversal(txn, "dispute", "7", "maker");
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String checker = "c" + i;
            results.add(pool.submit(() -> {
                start.await();
                try {
                    service.approve(r.getId(), checker, checker, "ok");
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            }));
        }
        start.countDown();
        int winners = 0;
        for (Future<Boolean> f : results) if (f.get(60, TimeUnit.SECONDS)) winners++;
        pool.shutdown();

        assertThat(winners).isEqualTo(1);
        assertThat(approvals.findById(r.getId()).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        verify(rest, times(1)).postForObject(argThat(path("/ledger/journals/77/reverse")), any(HttpEntity.class), eq(String.class));
        assertThat(transactions.findById(txn).orElseThrow().getState()).isIn(TransactionState.REVERSED,
                TransactionState.COMPENSATION_PENDING, TransactionState.COMPENSATING);
    }

    @Test
    void decidedRequestsCanNotBeDecidedAgainAndRejectionMovesNoMoney() {
        Long txn = completedPayment();
        ApprovalRequest r = service.requestReversal(txn, "dispute", "7", "maker");
        service.reject(r.getId(), "8", "checker", "invalid claim");

        assertThatThrownBy(() -> service.approve(r.getId(), "9", "other", null)).isInstanceOf(InvalidStateException.class);
        assertThat(transactions.findById(txn).orElseThrow().getState()).isEqualTo(TransactionState.COMPLETED);
        verify(rest, never()).postForObject(any(URI.class), any(), eq(String.class));
        // after a decision a new request is allowed again
        service.requestReversal(txn, "new evidence", "7", "maker");
    }
}

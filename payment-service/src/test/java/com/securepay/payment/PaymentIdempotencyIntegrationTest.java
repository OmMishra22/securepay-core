package com.securepay.payment;

import com.securepay.payment.exception.IdempotencyConflictException;
import com.securepay.payment.model.PaymentRequest;
import com.securepay.payment.model.PaymentResponse;
import com.securepay.payment.repository.TransactionRepository;
import com.securepay.payment.service.TransactionSagaService;
import com.securepay.payment.service.TransactionSagaService.LedgerAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Real MySQL (unique index on the key) with the ledger mocked: proves duplicate keys have one effect. */
@Testcontainers
@SpringBootTest(properties = {"saga.recovery.enabled=false", "reconciliation.schedule.enabled=false", "outbox.enabled=false", "INTERNAL_SECRET=test-secret",
        "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw"})
class PaymentIdempotencyIntegrationTest {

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
    @Autowired TransactionSagaService service;
    @Autowired TransactionRepository transactions;
    @Autowired com.securepay.payment.service.SagaStore store;

    private static org.mockito.ArgumentMatcher<URI> path(String p) {
        return uri -> uri != null && uri.getPath().equals(p);
    }

    @BeforeEach
    void ledgerAlwaysSucceeds() {
        reset(rest);
        when(policy.current()).thenReturn(new com.securepay.payment.service.PaymentPolicy(true, new BigDecimal("0.01"), new BigDecimal("100000")));
        when(rest.postForObject(argThat(path("/ledger/accounts")), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenAnswer(inv -> {
                    Map<?, ?> body = (Map<?, ?>) ((HttpEntity<?>) inv.getArgument(1)).getBody();
                    return new LedgerAccount("USER:1".equals(body.get("ownerRef")) ? 11L : 22L, BigDecimal.ZERO);
                });
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(ResponseEntity.ok(new LedgerAccount(11L, BigDecimal.TEN)));
    }

    private static PaymentRequest request(String amount) {
        PaymentRequest r = new PaymentRequest();
        r.setFromUserId(1L);
        r.setToUserId(2L);
        r.setAmount(new BigDecimal(amount));
        return r;
    }

    @Test
    @SuppressWarnings("unchecked")
    void concurrentDuplicateKeysProduceOneTransactionAndOneLedgerReference() throws Exception {
        String key = "idem-" + UUID.randomUUID();
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PaymentResponse>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return service.processPayment(request("25.00"), key);
            }));
        }
        start.countDown();
        List<Long> ids = new ArrayList<>();
        for (Future<PaymentResponse> f : futures) {
            PaymentResponse response = f.get(60, TimeUnit.SECONDS);
            assertThat(response.getStatus()).isIn("COMPLETED", "INITIATED", "POSTING");
            ids.add(response.getTransactionId());
        }
        pool.shutdown();

        assertThat(ids.stream().distinct().count()).isEqualTo(1);
        assertThat(transactions.findByCorrelationId(key)).isPresent();
        assertThat(transactions.findAll().stream().filter(t -> key.equals(t.getCorrelationId())).count()).isEqualTo(1);

        // The lease lets exactly one executor reach the ledger, and it used the payment's own reference.
        assertThat(transactions.findByCorrelationId(key).orElseThrow().getState().name()).isEqualTo("COMPLETED");
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest, times(1)).postForObject(argThat(path("/ledger/journals")), captor.capture(), eq(String.class));
        assertThat(captor.getAllValues()).extracting(e -> e.getBody().get("reference"))
                .containsOnly("PAYMENT:" + ids.get(0));
    }

    @Test
    void sameKeyDifferentPayloadIsRejectedAndOriginalIsUntouched() {
        String key = "idem-" + UUID.randomUUID();
        PaymentResponse first = service.processPayment(request("10"), key);
        assertThat(first.getStatus()).isEqualTo("COMPLETED");

        assertThatThrownBy(() -> service.processPayment(request("11"), key))
                .isInstanceOf(IdempotencyConflictException.class);

        PaymentResponse replay = service.processPayment(request("10.00"), key);
        assertThat(replay.isReplayed()).isTrue();
        assertThat(replay.getTransactionId()).isEqualTo(first.getTransactionId());
        assertThat(transactions.findByCorrelationId(key).orElseThrow().getAmount()).isEqualByComparingTo("10");
    }

    @Test
    void stuckPostingPaymentIsClaimedExclusivelyAndRecoveredWithFullHistory() {
        var stuck = new com.securepay.payment.model.Transaction(1L, 2L, new BigDecimal("5.5000"), "stuck-" + UUID.randomUUID());
        stuck.setState(com.securepay.payment.model.TransactionState.POSTING);
        stuck.setNextAttemptAt(java.time.Instant.now().minusSeconds(5));
        Long id = store.create(stuck).getId();

        assertThat(store.dueIds(50, java.time.Duration.ofHours(1))).contains(id);
        assertThat(store.claim(id, java.time.Duration.ofSeconds(30))).isTrue();
        assertThat(store.claim(id, java.time.Duration.ofSeconds(30))).as("second claim while leased").isFalse();
        assertThat(store.dueIds(50, java.time.Duration.ZERO)).as("leased payments are not due").doesNotContain(id);
        store.release(id);

        int processed = service.recoverDue(50, java.time.Duration.ofHours(1));

        assertThat(processed).isGreaterThanOrEqualTo(1);
        var done = transactions.findById(id).orElseThrow();
        assertThat(done.getState()).isEqualTo(com.securepay.payment.model.TransactionState.COMPLETED);
        assertThat(done.getLeaseUntil()).isNull();
        assertThat(store.history(id)).extracting(e -> e.getToState().name()).containsExactly("POSTING", "COMPLETED");
    }
}

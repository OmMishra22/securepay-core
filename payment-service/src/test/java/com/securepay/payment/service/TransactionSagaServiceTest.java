package com.securepay.payment.service;

import com.securepay.payment.exception.IdempotencyConflictException;
import com.securepay.payment.exception.ValidationException;
import com.securepay.payment.model.PaymentRequest;
import com.securepay.payment.model.PaymentResponse;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.model.SagaEvent;
import com.securepay.payment.repository.SagaEventRepository;
import com.securepay.payment.repository.TransactionRepository;
import org.springframework.transaction.PlatformTransactionManager;
import com.securepay.payment.service.TransactionSagaService.LedgerAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class TransactionSagaServiceTest {

    private TransactionRepository repo;
    private SagaEventRepository events;
    private com.securepay.payment.repository.OutboxEventRepository outbox;
    private final java.util.Map<Long, Transaction> db = new java.util.HashMap<>();
    private RestTemplate rest;
    private PolicyProvider policy;
    private TransactionSagaService service;

    @BeforeEach
    void setUp() {
        repo = mock(TransactionRepository.class);
        rest = mock(RestTemplate.class);
        when(repo.findByCorrelationId(any())).thenAnswer(inv -> db.values().stream()
                .filter(t -> inv.getArgument(0).equals(t.getCorrelationId())).findFirst());
        when(repo.save(any(Transaction.class))).thenAnswer(inv -> {
            Transaction t = inv.getArgument(0);
            if (t.getId() == null) t.setId(7L);
            db.put(t.getId(), t);
            return t;
        });
        when(repo.claim(any(), any(), any())).thenReturn(1);
        when(repo.findById(any())).thenAnswer(inv -> Optional.ofNullable(db.get(inv.getArgument(0, Long.class))));
        events = mock(SagaEventRepository.class);
        outbox = mock(com.securepay.payment.repository.OutboxEventRepository.class);
        when(outbox.save(any(com.securepay.payment.model.OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(events.save(any(SagaEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        policy = mock(PolicyProvider.class);
        when(policy.current()).thenReturn(new PaymentPolicy(true, new BigDecimal("0.01"), new BigDecimal("100000")));
        MockEnvironment env = new MockEnvironment()
                .withProperty("LEDGER_URL", "http://ledger")
                .withProperty("saga.retry.max-attempts", "3")
                .withProperty("INTERNAL_SECRET", "test-secret")
                .withProperty("LEDGER_USER", "ledger-test").withProperty("LEDGER_PASSWORD", "ledger-test-pw");
        service = new TransactionSagaService(repo, new SagaStore(repo, events, outbox, new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules(), mock(PlatformTransactionManager.class)), policy, rest, env);
        // account opening: user 1 -> ledger account 11, user 2 -> ledger account 22
        when(rest.postForObject(argThat(path("/ledger/accounts")), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenAnswer(inv -> {
                    Map<?, ?> body = (Map<?, ?>) ((HttpEntity<?>) inv.getArgument(1)).getBody();
                    return new LedgerAccount("USER:1".equals(body.get("ownerRef")) ? 11L : 22L, BigDecimal.ZERO);
                });
    }

    private static org.mockito.ArgumentMatcher<URI> path(String suffix) {
        return uri -> uri != null && uri.getPath().equals(suffix);
    }

    private static PaymentRequest request(String amount) {
        PaymentRequest r = new PaymentRequest();
        r.setFromUserId(1L);
        r.setToUserId(2L);
        r.setAmount(new BigDecimal(amount));
        r.setCorrelationId("corr-1");
        return r;
    }

    @Test
    @SuppressWarnings("unchecked")
    void successPostsOneBalancedJournalWithExactAmount() {
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(ResponseEntity.ok(new LedgerAccount(11L, new BigDecimal("89.90"))));

        PaymentResponse response = service.processPayment(request("10.10"), null);

        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        assertThat(response.getFromUserBalance()).isEqualByComparingTo("89.90");
        assertThat(response.getToUserBalance()).as("the sender must not learn the recipient's balance").isNull();
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest, times(1)).postForObject(argThat(path("/ledger/journals")), captor.capture(), eq(String.class));
        Map<String, Object> journal = captor.getValue().getBody();
        assertThat(journal.get("reference")).isEqualTo("PAYMENT:7");
        List<Map<String, Object>> lines = (List<Map<String, Object>>) journal.get("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("direction", "DEBIT").containsEntry("accountId", 11L);
        assertThat(lines.get(1)).containsEntry("direction", "CREDIT").containsEntry("accountId", 22L);
        assertThat((BigDecimal) lines.get(0).get("amount")).isEqualByComparingTo("10.10");
        assertThat((BigDecimal) lines.get(1).get("amount")).isEqualByComparingTo("10.10");
    }

    @Test
    void ledgerRejectionFailsTransactionWithoutFurtherLedgerCalls() {
        when(rest.postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.UNPROCESSABLE_ENTITY, "Unprocessable",
                        new HttpHeaders(), "{\"errorCode\":\"INSUFFICIENT_FUNDS\"}".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8));

        PaymentResponse response = service.processPayment(request("500"), null);

        assertThat(response.getStatus()).isEqualTo("FAILED");
        assertThat(response.getFailureCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(response.getMessage()).contains("Insufficient balance").doesNotContain("422").doesNotContain("ledger");
        assertThat(response.getFromUserBalance()).isNull();
        verify(rest, times(1)).postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class));
        verify(rest, never()).postForObject(argThat(path("/ledger/reverse")), any(), any());
    }

    @Test
    void timeoutIsAnUnknownOutcomeNotAFailure() {
        when(rest.postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getStatus()).isEqualTo("POSTING");
        assertThat(response.getMessage()).contains("unknown");
        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(repo, atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues()).noneMatch(t -> t.getState() == TransactionState.FAILED);
    }

    @Test
    void unreadableBalanceIsNullNeverZero() {
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenThrow(new ResourceAccessException("connection refused"));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        assertThat(response.getFromUserBalance()).isNull();
        assertThat(response.getToUserBalance()).isNull();
    }

    @Test
    void selfTransferIsRejected() {
        PaymentRequest r = request("10");
        r.setToUserId(1L);
        assertThatThrownBy(() -> service.processPayment(r, null)).isInstanceOf(ValidationException.class);
        verifyNoInteractions(rest);
    }

    @Test
    void finalTransactionIsReplayedWithoutTouchingTheLedger() {
        Transaction done = new Transaction(1L, 2L, new BigDecimal("10"), "corr-1");
        done.setId(5L);
        done.setState(TransactionState.COMPLETED);
        when(repo.findByCorrelationId("corr-1")).thenReturn(Optional.of(done));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getTransactionId()).isEqualTo(5L);
        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        verifyNoInteractions(rest);
    }

    @Test
    void missingIdempotencyKeyIsRejectedBeforeAnyWork() {
        PaymentRequest r = request("10");
        r.setCorrelationId(null);
        assertThatThrownBy(() -> service.processPayment(r, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.processPayment(r, "  ")).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.processPayment(r, "bad key!")).isInstanceOf(ValidationException.class);
        verifyNoInteractions(rest);
        verify(repo, never()).save(any());
    }

    @Test
    void headerKeyWinsOverBodyCorrelationIdAndFingerprintIsStored() {
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(ResponseEntity.ok(new LedgerAccount(11L, BigDecimal.ONE)));

        PaymentResponse response = service.processPayment(request("10"), "hdr-key-1");

        assertThat(response.getCorrelationId()).isEqualTo("hdr-key-1");
        verify(repo).findByCorrelationId("hdr-key-1");
        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(repo, atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues().get(0).getCorrelationId()).isEqualTo("hdr-key-1");
        assertThat(saved.getAllValues().get(0).getRequestFingerprint())
                .isEqualTo(PaymentIdempotency.fingerprint(1L, 2L, new BigDecimal("10")));
    }

    @Test
    void sameKeyWithDifferentPayloadIsRejectedWithoutTouchingTheLedger() {
        Transaction done = new Transaction(1L, 2L, new BigDecimal("10"), "corr-1");
        done.setId(5L);
        done.setState(TransactionState.COMPLETED);
        done.setRequestFingerprint(PaymentIdempotency.fingerprint(1L, 2L, new BigDecimal("10")));
        when(repo.findByCorrelationId("corr-1")).thenReturn(Optional.of(done));

        assertThatThrownBy(() -> service.processPayment(request("11"), null))
                .isInstanceOf(IdempotencyConflictException.class).hasMessageContaining("corr-1");
        verifyNoInteractions(rest);
    }

    @Test
    void sameKeyWithEquivalentAmountFormattingIsAReplayWithReplayedFlag() {
        Transaction done = new Transaction(1L, 2L, new BigDecimal("10"), "corr-1");
        done.setId(5L);
        done.setState(TransactionState.COMPLETED);
        done.setRequestFingerprint(PaymentIdempotency.fingerprint(1L, 2L, new BigDecimal("10")));
        when(repo.findByCorrelationId("corr-1")).thenReturn(Optional.of(done));

        PaymentResponse response = service.processPayment(request("10.00"), null);

        assertThat(response.isReplayed()).isTrue();
        assertThat(response.getTransactionId()).isEqualTo(5L);
        verifyNoInteractions(rest);
    }

    @Test
    void retryOfAnInFlightTransactionReusesItAndPostsTheSameLedgerReference() {
        Transaction pending = new Transaction(1L, 2L, new BigDecimal("10"), "corr-1");
        pending.setId(9L);
        pending.setRequestFingerprint(PaymentIdempotency.fingerprint(1L, 2L, new BigDecimal("10")));
        when(repo.findByCorrelationId("corr-1")).thenReturn(Optional.of(pending));
        db.put(9L, pending);
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(ResponseEntity.ok(new LedgerAccount(11L, BigDecimal.ONE)));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest).postForObject(argThat(path("/ledger/journals")), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getBody().get("reference")).isEqualTo("PAYMENT:9");
        verify(repo, never()).save(argThat((Transaction t) -> t.getId() == null));
    }

    @Test
    void unknownOutcomesBackOffThenGoToManualReviewNeverFailed() {
        when(rest.postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        PaymentResponse first = service.processPayment(request("10"), null);
        Transaction t = db.get(first.getTransactionId());
        assertThat(t.getState()).isEqualTo(TransactionState.POSTING);
        assertThat(t.getAttemptCount()).isEqualTo(1);
        assertThat(t.getNextAttemptAt()).isAfter(java.time.Instant.now());
        assertThat(t.getLeaseUntil()).isNull();

        service.processPayment(request("10"), null);
        PaymentResponse third = service.processPayment(request("10"), null);

        assertThat(third.getStatus()).isEqualTo("MANUAL_REVIEW");
        assertThat(db.get(7L).getAttemptCount()).isEqualTo(3);
        assertThat(db.values()).noneMatch(x -> x.getState() == TransactionState.FAILED);
    }

    @Test
    void recoveryWorkerCompletesAPostingPaymentUsingTheSameLedgerReference() {
        Transaction stuck = new Transaction(1L, 2L, new BigDecimal("10"), "corr-1");
        stuck.setId(9L);
        stuck.setState(TransactionState.POSTING);
        db.put(9L, stuck);
        when(repo.findDueIds(any(), any(), any(), any())).thenReturn(List.of(9L));

        int n = service.recoverDue(10, java.time.Duration.ZERO);

        assertThat(n).isEqualTo(1);
        assertThat(db.get(9L).getState()).isEqualTo(TransactionState.COMPLETED);
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest).postForObject(argThat(path("/ledger/journals")), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getBody().get("reference")).isEqualTo("PAYMENT:9");
    }

    @Test
    void paymentHeldByAnotherExecutorIsNotPostedTwice() {
        when(repo.claim(any(), any(), any())).thenReturn(0);

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getMessage()).contains("being processed");
        verify(rest, never()).postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void historyRowIsWrittenForEveryTransitionOnTheHappyPath() {
        service.processPayment(request("10"), null);

        ArgumentCaptor<SagaEvent> captor = ArgumentCaptor.forClass(SagaEvent.class);
        verify(events, atLeast(3)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(SagaEvent::getToState)
                .containsExactly(TransactionState.INITIATED, TransactionState.POSTING, TransactionState.COMPLETED);
    }

    // ---- compensation (Phase 2.2) ----

    private Transaction stored(long id, TransactionState state) {
        Transaction t = new Transaction(1L, 2L, new BigDecimal("10"), "corr-" + id);
        t.setId(id);
        t.setState(state);
        db.put(id, t);
        return t;
    }

    private void ledgerHasJournal(long journalId) {
        when(rest.exchange(argThat(path("/ledger/journals/by-reference/PAYMENT:5")), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(TransactionSagaService.LedgerJournal.class)))
                .thenReturn(ResponseEntity.ok(new TransactionSagaService.LedgerJournal(journalId)));
    }

    private static org.mockito.ArgumentMatcher<URI> reversePath(long journalId) {
        return path("/ledger/journals/" + journalId + "/reverse");
    }

    @Test
    void reversingACompletedPaymentUsesTheLedgerReversalAndEndsReversed() {
        stored(5, TransactionState.COMPLETED);
        ledgerHasJournal(77);

        var view = service.requestReversal(5L, "customer dispute");

        assertThat(view.state()).isEqualTo("REVERSED");
        assertThat(view.compensationReason()).isEqualTo("customer dispute");
        verify(rest, times(1)).postForObject(argThat(reversePath(77)), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void ledgerRefusingTheReversalGoesToManualReviewNotReversedNorFailed() {
        stored(5, TransactionState.COMPLETED);
        ledgerHasJournal(77);
        when(rest.postForObject(argThat(reversePath(77)), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.UNPROCESSABLE_ENTITY, "Unprocessable",
                        new HttpHeaders(), "{\"errorCode\":\"INSUFFICIENT_FUNDS\"}".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8));

        var view = service.requestReversal(5L, "dispute");

        assertThat(view.state()).isEqualTo("MANUAL_REVIEW");
        assertThat(view.lastError()).contains("INSUFFICIENT_FUNDS");
    }

    @Test
    void reversalTimeoutIsUnknownAndRetriedNotAssumedFailed() {
        stored(5, TransactionState.COMPLETED);
        ledgerHasJournal(77);
        when(rest.postForObject(argThat(reversePath(77)), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        var view = service.requestReversal(5L, "dispute");

        assertThat(view.state()).isEqualTo("COMPENSATION_PENDING");
        assertThat(view.attemptCount()).isEqualTo(1);
        assertThat(view.nextAttemptAt()).isAfter(java.time.Instant.now());
    }

    @Test
    void onlyCompletedPaymentsCanBeReversed() {
        stored(5, TransactionState.FAILED);
        stored(6, TransactionState.INITIATED);

        assertThatThrownBy(() -> service.requestReversal(5L, "x"))
                .isInstanceOf(com.securepay.payment.exception.InvalidStateException.class);
        assertThatThrownBy(() -> service.requestReversal(6L, "x"))
                .isInstanceOf(com.securepay.payment.exception.InvalidStateException.class);
        assertThatThrownBy(() -> service.requestReversal(99L, "x"))
                .isInstanceOf(com.securepay.payment.exception.ResourceNotFoundException.class);
        verifyNoInteractions(rest);
    }

    @Test
    void repeatingAReversalOfAnAlreadyReversedPaymentDoesNothing() {
        stored(5, TransactionState.REVERSED);

        var view = service.requestReversal(5L, "again");

        assertThat(view.state()).isEqualTo("REVERSED");
        verifyNoInteractions(rest);
    }

    @Test
    void operatorRetryResumesTheStuckReversalStep() {
        stored(5, TransactionState.MANUAL_REVIEW);
        when(events.findByTransactionIdOrderByIdAsc(5L)).thenReturn(List.of(
                new SagaEvent(5L, TransactionState.COMPENSATING, TransactionState.MANUAL_REVIEW, "COMPENSATION_REJECTED", null)));
        ledgerHasJournal(77);

        var view = service.retryManualReview(5L, "op-1");

        assertThat(view.state()).isEqualTo("REVERSED");
        verify(events).save(argThat((SagaEvent e) -> "OPERATOR_RETRY".equals(e.getStep()) && "op-1".equals(e.getActor())));
        verify(rest).postForObject(argThat(reversePath(77)), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void operatorRetryOfAStuckPostingResumesPostingWithTheSameReference() {
        stored(5, TransactionState.MANUAL_REVIEW);
        when(events.findByTransactionIdOrderByIdAsc(5L)).thenReturn(List.of(
                new SagaEvent(5L, TransactionState.POSTING, TransactionState.MANUAL_REVIEW, "RETRIES_EXHAUSTED", null)));

        var view = service.retryManualReview(5L, "op-1");

        assertThat(view.state()).isEqualTo("COMPLETED");
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest).postForObject(argThat(path("/ledger/journals")), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getBody().get("reference")).isEqualTo("PAYMENT:5");
    }

    @Test
    void manualRetryIsRejectedUnlessInManualReview() {
        stored(5, TransactionState.COMPLETED);
        assertThatThrownBy(() -> service.retryManualReview(5L, "op-1"))
                .isInstanceOf(com.securepay.payment.exception.InvalidStateException.class);
    }

    // ---- parameter-driven policy (Phase 4.2) ----

    @Test
    void amountAboveTheConfiguredMaximumIsRefusedBeforeAnyRowOrLedgerCall() {
        assertThatThrownBy(() -> service.processPayment(request("100000.01"), null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("maximum")
                .extracting("errorCode").isEqualTo("AMOUNT_ABOVE_MAXIMUM");
        assertThatThrownBy(() -> service.processPayment(request("0.001"), null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("minimum")
                .extracting("errorCode").isEqualTo("AMOUNT_BELOW_MINIMUM");
        verify(repo, never()).save(any());
        verifyNoInteractions(rest);
    }

    @Test
    void killSwitchAndUnavailablePolicyRefuseNewPaymentsWithoutSideEffects() {
        when(policy.current()).thenReturn(new PaymentPolicy(false, BigDecimal.ONE, BigDecimal.TEN));
        assertThatThrownBy(() -> service.processPayment(request("5"), null))
                .isInstanceOf(com.securepay.payment.exception.ServiceUnavailableException.class).hasMessageContaining("disabled")
                .extracting("errorCode").isEqualTo("PAYMENTS_DISABLED");

        when(policy.current()).thenThrow(new PolicyProvider.PolicyUnavailableException("none", null));
        assertThatThrownBy(() -> service.processPayment(request("5"), null))
                .isInstanceOf(com.securepay.payment.exception.ServiceUnavailableException.class)
                .extracting("errorCode").isEqualTo("POLICY_UNAVAILABLE");
        verify(repo, never()).save(any());
        verifyNoInteractions(rest);
    }

    @Test
    void disabledPaymentsDoNotBlockReplaysOrInFlightRecovery() {
        Transaction done = new Transaction(1L, 2L, new BigDecimal("10"), "corr-1");
        done.setId(5L);
        done.setState(TransactionState.COMPLETED);
        done.setRequestFingerprint(PaymentIdempotency.fingerprint(1L, 2L, new BigDecimal("10")));
        db.put(5L, done);
        when(policy.current()).thenReturn(new PaymentPolicy(false, BigDecimal.ONE, BigDecimal.TEN));

        assertThat(service.processPayment(request("10"), null).isReplayed()).isTrue();

        Transaction stuck = new Transaction(1L, 2L, new BigDecimal("500"), "corr-2");
        stuck.setId(9L);
        stuck.setState(TransactionState.POSTING);
        db.put(9L, stuck);
        when(repo.findDueIds(any(), any(), any(), any())).thenReturn(List.of(9L));
        assertThat(service.recoverDue(10, java.time.Duration.ZERO)).isEqualTo(1);
        assertThat(db.get(9L).getState()).isEqualTo(TransactionState.COMPLETED);
    }

    // ---- transactional outbox (Phase 5.1) ----

    @Test
    void completedPaymentWritesExactlyOnePaymentCompletedOutboxEvent() {
        service.processPayment(request("10"), null);

        ArgumentCaptor<com.securepay.payment.model.OutboxEvent> captor = ArgumentCaptor.forClass(com.securepay.payment.model.OutboxEvent.class);
        verify(outbox).save(captor.capture());
        var e = captor.getValue();
        assertThat(e.getEventType()).isEqualTo("PAYMENT_COMPLETED");
        assertThat(e.getAggregateId()).isEqualTo(7L);
        assertThat(e.getPayload()).contains("\"type\":\"PAYMENT_COMPLETED\"").contains("\"amount\":\"10\"").contains(e.getEventId());
    }

    @Test
    void failedUnknownAndRetryStepsDoNotEmitEventsButManualReviewAndReversalDo() {
        when(rest.postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));
        service.processPayment(request("10"), null); // unknown outcome: stays POSTING, no event yet
        verify(outbox, never()).save(any(com.securepay.payment.model.OutboxEvent.class));

        service.processPayment(request("10"), null);
        service.processPayment(request("10"), null); // retries exhausted -> MANUAL_REVIEW
        ArgumentCaptor<com.securepay.payment.model.OutboxEvent> captor = ArgumentCaptor.forClass(com.securepay.payment.model.OutboxEvent.class);
        verify(outbox).save(captor.capture());
        assertThat(captor.getValue().getEventType()).isEqualTo("PAYMENT_NEEDS_REVIEW");
    }

    @Test
    void historyEntriesAreSeenFromTheCallersViewpointNewestFirstWithoutInternals() {
        Transaction sent = new Transaction(1L, 2L, new BigDecimal("10.50"), "k1");
        sent.setId(1L);
        sent.setCreatedAt(java.time.Instant.parse("2026-12-01T10:00:00Z"));
        Transaction received = new Transaction(3L, 1L, new BigDecimal("4.00"), "k2");
        received.setId(2L);
        received.setCreatedAt(java.time.Instant.parse("2026-12-02T10:00:00Z"));
        when(repo.findByFromUserIdOrToUserId(1L, 1L)).thenReturn(java.util.List.of(sent, received));

        var entries = service.getHistoryEntries(1L);

        assertThat(entries).extracting(e -> e.id() + ":" + e.direction() + ":" + e.counterpartyId())
                .containsExactly("2:RECEIVED:3", "1:SENT:2");
        assertThat(entries.get(1).amount()).isEqualByComparingTo("10.50");
    }
}

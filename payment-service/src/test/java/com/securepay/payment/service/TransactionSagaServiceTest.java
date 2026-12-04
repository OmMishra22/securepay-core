package com.securepay.payment.service;

import com.securepay.payment.exception.IdempotencyConflictException;
import com.securepay.payment.exception.ValidationException;
import com.securepay.payment.model.PaymentRequest;
import com.securepay.payment.model.PaymentResponse;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.repository.TransactionRepository;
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
    private RestTemplate rest;
    private TransactionSagaService service;

    @BeforeEach
    void setUp() {
        repo = mock(TransactionRepository.class);
        rest = mock(RestTemplate.class);
        when(repo.findByCorrelationId(any())).thenReturn(Optional.empty());
        when(repo.save(any(Transaction.class))).thenAnswer(inv -> {
            Transaction t = inv.getArgument(0);
            if (t.getId() == null) t.setId(7L);
            return t;
        });
        MockEnvironment env = new MockEnvironment()
                .withProperty("LEDGER_URL", "http://ledger").withProperty("NOTIFICATION_URL", "http://notif");
        service = new TransactionSagaService(repo, rest, env);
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

        assertThat(response.getStatus()).isEqualTo("CREDITED");
        assertThat(response.getFromUserBalance()).isEqualByComparingTo("89.90");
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
        assertThat(response.getMessage()).contains("422").contains("INSUFFICIENT_FUNDS");
        assertThat(response.getFromUserBalance()).isNull();
        verify(rest, times(1)).postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class));
        verify(rest, never()).postForObject(argThat(path("/ledger/reverse")), any(), any());
    }

    @Test
    void timeoutIsAnUnknownOutcomeNotAFailure() {
        when(rest.postForObject(argThat(path("/ledger/journals")), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getStatus()).isEqualTo("INITIATED");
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

        assertThat(response.getStatus()).isEqualTo("CREDITED");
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
        done.setState(TransactionState.CREDITED);
        when(repo.findByCorrelationId("corr-1")).thenReturn(Optional.of(done));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getTransactionId()).isEqualTo(5L);
        assertThat(response.getStatus()).isEqualTo("CREDITED");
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
        done.setState(TransactionState.CREDITED);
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
        done.setState(TransactionState.CREDITED);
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
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(ResponseEntity.ok(new LedgerAccount(11L, BigDecimal.ONE)));

        PaymentResponse response = service.processPayment(request("10"), null);

        assertThat(response.getStatus()).isEqualTo("CREDITED");
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest).postForObject(argThat(path("/ledger/journals")), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getBody().get("reference")).isEqualTo("PAYMENT:9");
        verify(repo, never()).save(argThat((Transaction t) -> t.getId() == null));
    }
}

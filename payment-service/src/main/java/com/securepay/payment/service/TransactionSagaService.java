package com.securepay.payment.service;

import com.securepay.payment.exception.IdempotencyConflictException;
import com.securepay.payment.exception.ValidationException;
import com.securepay.payment.model.PaymentRequest;
import com.securepay.payment.model.PaymentResponse;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.repository.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Payment orchestration. The money movement is ONE atomic, idempotent ledger journal
 * (reference = PAYMENT:{transactionId}), so there is no half-done debit to compensate.
 *
 * Outcome handling:
 *  - 2xx from the ledger        -> posted; transaction becomes CREDITED (final success).
 *  - 4xx from the ledger        -> confirmed rejection, nothing was posted; transaction becomes FAILED.
 *  - timeout / 5xx / I/O error  -> UNKNOWN outcome. The transaction stays INITIATED and is NOT failed;
 *                                  retrying with the same correlationId re-posts the same reference, which the
 *                                  ledger applies at most once. (Automatic recovery worker: Phase 2.)
 *
 * No database transaction is held open around remote calls.
 */
@Service
public class TransactionSagaService {
    private static final Logger logger = LoggerFactory.getLogger(TransactionSagaService.class);

    /** Subset of the ledger's account view that this service needs. */
    public record LedgerAccount(Long id, BigDecimal balance) {
    }

    private final TransactionRepository transactionRepository;
    private final RestTemplate restTemplate;
    private final String ledgerUrl;
    private final String notificationUrl;
    private final String internalSecret;
    private final String ledgerUser;
    private final String ledgerPassword;
    private final String notificationUser;
    private final String notificationPassword;
    private final String currency;

    public TransactionSagaService(TransactionRepository transactionRepository,
                                  RestTemplate restTemplate,
                                  Environment environment) {
        this.transactionRepository = transactionRepository;
        this.restTemplate = restTemplate;
        this.ledgerUrl = environment.getProperty("LEDGER_URL", "http://ledger-service:8080");
        this.notificationUrl = environment.getProperty("NOTIFICATION_URL", "http://notification-service:8080");
        this.internalSecret = environment.getProperty("INTERNAL_SECRET", "secret-key");
        this.ledgerUser = environment.getProperty("LEDGER_USER", "ledger");
        this.ledgerPassword = environment.getProperty("LEDGER_PASSWORD", "ledger-password");
        this.notificationUser = environment.getProperty("NOTIFICATION_USER", "notification");
        this.notificationPassword = environment.getProperty("NOTIFICATION_PASSWORD", "notification-password");
        this.currency = environment.getProperty("PAYMENT_CURRENCY", "INR");
    }

    /**
     * @param idempotencyKeyHeader value of the Idempotency-Key header; falls back to the body's correlationId.
     *                             One key = at most one financial effect. Same key + different payload is rejected.
     */
    public PaymentResponse processPayment(PaymentRequest request, String idempotencyKeyHeader) {
        if (request.getFromUserId().equals(request.getToUserId())) {
            throw new ValidationException("Sender and receiver must be different users");
        }
        String correlationId = idempotencyKeyHeader != null && !idempotencyKeyHeader.isBlank()
                ? idempotencyKeyHeader.trim() : request.getCorrelationId();
        if (correlationId == null || correlationId.isBlank()) {
            throw new ValidationException("An Idempotency-Key header (or correlationId) is required");
        }
        if (!PaymentIdempotency.isValidKey(correlationId)) {
            throw new ValidationException("Idempotency-Key must be 1-100 characters of letters, digits, '.', '_', ':' or '-'");
        }
        request.setCorrelationId(correlationId);
        String fingerprint = PaymentIdempotency.fingerprint(request.getFromUserId(), request.getToUserId(), request.getAmount());

        Transaction transaction = transactionRepository.findByCorrelationId(correlationId)
                .orElseGet(() -> createTransaction(request, fingerprint));

        // Covers both a plain retry and the loser of a concurrent insert race (both re-read the winner's row).
        if (transaction.getRequestFingerprint() != null && !transaction.getRequestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException("Idempotency-Key '" + correlationId
                    + "' was already used with a different payment payload");
        }

        if (isFinalState(transaction.getState())) {
            logger.info("Replay for correlationId={} returning txnId={} state={}",
                    correlationId, transaction.getId(), transaction.getState());
            PaymentResponse replay = response(transaction, correlationId, "Idempotent replay returned existing status", null, null);
            replay.setReplayed(true);
            return replay;
        }

        logger.info("Processing payment txnId={} from={} to={} amount={} correlationId={}",
                transaction.getId(), transaction.getFromUserId(), transaction.getToUserId(),
                transaction.getAmount(), correlationId);

        LedgerAccount from;
        LedgerAccount to;
        try {
            from = openAccount(transaction.getFromUserId());
            to = openAccount(transaction.getToUserId());
            postTransfer(transaction, from, to);
        } catch (HttpClientErrorException rejected) {
            // Confirmed rejection: the ledger is atomic, so nothing was posted.
            return fail(transaction, correlationId, describe(rejected));
        } catch (RestClientException unknown) {
            // Timeout / 5xx / connection loss: the posting may or may not have happened. Do NOT fail.
            logger.warn("Unknown ledger outcome for txnId={}: {}", transaction.getId(), unknown.getMessage());
            return response(transaction, correlationId,
                    "Outcome unknown; retry with the same correlationId to complete safely", null, null);
        }

        transaction.setState(TransactionState.CREDITED);
        transaction.setUpdatedAt(Instant.now());
        transactionRepository.save(transaction);
        sendNotification(transaction, "Payment completed for transaction " + transaction.getId());

        BigDecimal fromBalance = balanceOrNull(from.id());
        BigDecimal toBalance = balanceOrNull(to.id());
        logger.info("Payment completed txnId={}", transaction.getId());
        return response(transaction, correlationId, "Payment completed successfully", fromBalance, toBalance);
    }

    public String getHistory(Long userId) {
        logger.info("Fetching payment history for userId={}", userId);
        return transactionRepository.findByFromUserIdOrToUserId(userId, userId).stream()
                .map(it -> String.format("%d %s %s -> %s %s", it.getId(), it.getState(), it.getFromUserId(),
                        it.getToUserId(), it.getAmount().toPlainString()))
                .reduce("", (acc, item) -> acc + item + "\n");
    }

    private Transaction createTransaction(PaymentRequest request, String fingerprint) {
        String correlationId = request.getCorrelationId();
        try {
            Transaction created = new Transaction(request.getFromUserId(), request.getToUserId(),
                    request.getAmount(), correlationId);
            created.setRequestFingerprint(fingerprint);
            return transactionRepository.save(created);
        } catch (DataAccessException race) {
            // A concurrent request with the same key inserted first: duplicate-key, or the loser of a
            // gap-lock deadlock on the unique index. Either way, adopt the winner's row if it exists.
            return transactionRepository.findByCorrelationId(correlationId).orElseThrow(() -> race);
        }
    }

    private LedgerAccount openAccount(Long userId) {
        Map<String, Object> payload = Map.of("ownerRef", "USER:" + userId, "currency", currency, "type", "CUSTOMER");
        LedgerAccount account = restTemplate.postForObject(URI.create(ledgerUrl + "/ledger/accounts"),
                new HttpEntity<>(payload, jsonHeaders(ledgerUser, ledgerPassword)), LedgerAccount.class);
        if (account == null || account.id() == null) {
            throw new RestClientException("Ledger returned no account for user " + userId);
        }
        return account;
    }

    private void postTransfer(Transaction txn, LedgerAccount from, LedgerAccount to) {
        Map<String, Object> payload = Map.of(
                "reference", "PAYMENT:" + txn.getId(),
                "type", "TRANSFER",
                "currency", currency,
                "description", "Payment " + txn.getId(),
                "lines", List.of(
                        Map.of("accountId", from.id(), "direction", "DEBIT", "amount", txn.getAmount()),
                        Map.of("accountId", to.id(), "direction", "CREDIT", "amount", txn.getAmount())));
        restTemplate.postForObject(URI.create(ledgerUrl + "/ledger/journals"),
                new HttpEntity<>(payload, jsonHeaders(ledgerUser, ledgerPassword)), String.class);
    }

    /** Null (not zero) when the balance cannot be read: never report a balance we do not know. */
    private BigDecimal balanceOrNull(Long accountId) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Internal-Secret", internalSecret);
            headers.setBasicAuth(ledgerUser, ledgerPassword);
            ResponseEntity<LedgerAccount> reply = restTemplate.exchange(
                    URI.create(ledgerUrl + "/ledger/accounts/" + accountId),
                    HttpMethod.GET, new HttpEntity<>(headers), LedgerAccount.class);
            LedgerAccount account = reply == null ? null : reply.getBody();
            return account == null ? null : account.balance();
        } catch (RestClientException ex) {
            logger.warn("Could not read balance for ledger account {}: {}", accountId, ex.getMessage());
            return null;
        }
    }

    private PaymentResponse fail(Transaction txn, String correlationId, String reason) {
        txn.setState(TransactionState.FAILED);
        txn.setFailureReason(reason.length() > 250 ? reason.substring(0, 250) : reason);
        txn.setUpdatedAt(Instant.now());
        transactionRepository.save(txn);
        sendNotification(txn, "Payment failed: " + reason);
        logger.warn("Payment rejected txnId={} reason={}", txn.getId(), reason);
        return response(txn, correlationId, reason, null, null);
    }

    private static String describe(HttpClientErrorException e) {
        String body = e.getResponseBodyAsString();
        return "Ledger rejected payment (" + e.getStatusCode().value() + ")"
                + (body == null || body.isBlank() ? "" : ": " + body);
    }

    private PaymentResponse response(Transaction txn, String correlationId, String message,
                                     BigDecimal fromBalance, BigDecimal toBalance) {
        PaymentResponse r = new PaymentResponse(txn.getId(), txn.getState().name(), message, fromBalance, toBalance);
        r.setCorrelationId(correlationId);
        return r;
    }

    private void sendNotification(Transaction transaction, String message) {
        try {
            Map<String, Object> payload = Map.of("userId", transaction.getFromUserId(), "message", message);
            restTemplate.postForObject(URI.create(notificationUrl + "/notifications"),
                    new HttpEntity<>(payload, jsonHeaders(notificationUser, notificationPassword)), String.class);
        } catch (Exception ex) {
            logger.warn("Failed to send notification for txnId={}: {}", transaction.getId(), ex.getMessage());
        }
    }

    private HttpHeaders jsonHeaders(String user, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Secret", internalSecret);
        headers.setBasicAuth(user, password);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private boolean isFinalState(TransactionState state) {
        return state == TransactionState.CREDITED || state == TransactionState.FAILED || state == TransactionState.REVERSED;
    }
}

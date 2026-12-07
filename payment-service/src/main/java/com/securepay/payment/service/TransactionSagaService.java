package com.securepay.payment.service;

import com.securepay.payment.exception.IdempotencyConflictException;
import com.securepay.payment.exception.InvalidStateException;
import com.securepay.payment.exception.ResourceNotFoundException;
import com.securepay.payment.exception.ServiceUnavailableException;
import com.securepay.payment.model.PaymentView;
import com.securepay.payment.model.SagaEvent;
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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Payment orchestration with a persistent state machine (see {@link TransactionState}).
 * The money movement is ONE atomic, idempotent ledger journal (reference = PAYMENT:{transactionId}).
 *
 * - The state is persisted (with a history row) BEFORE the remote call, so a crash never loses track of it.
 * - 2xx: COMPLETED. 4xx: confirmed rejection, nothing posted, FAILED.
 * - timeout / 5xx / I/O: UNKNOWN outcome. Never failed: stays POSTING with a backoff schedule; the recovery
 *   worker (or a client retry) re-posts the same reference, which the ledger applies at most once. After the
 *   retry budget is exhausted the payment goes to MANUAL_REVIEW, never to FAILED.
 * - A lease (lease_until, atomic claim) guarantees a single executor per payment across threads/instances.
 * No database transaction is held open around remote calls.
 */
@Service
public class TransactionSagaService {
    private static final Logger logger = LoggerFactory.getLogger(TransactionSagaService.class);

    /** Subset of the ledger's account view that this service needs. */
    public record LedgerAccount(Long id, BigDecimal balance) {
    }

    private final TransactionRepository transactionRepository;
    private final SagaStore store;
    private final PolicyProvider policyProvider;
    private final RestTemplate restTemplate;
    private final String ledgerUrl;
    private final String internalSecret;
    private final String ledgerUser;
    private final String ledgerPassword;
    private final String currency;
    private final RetryPolicy retryPolicy;
    private final Duration lease;

    public TransactionSagaService(TransactionRepository transactionRepository,
                                  SagaStore store,
                                  PolicyProvider policyProvider,
                                  RestTemplate restTemplate,
                                  Environment environment) {
        this.transactionRepository = transactionRepository;
        this.store = store;
        this.policyProvider = policyProvider;
        this.restTemplate = restTemplate;
        this.ledgerUrl = environment.getProperty("LEDGER_URL", "http://ledger-service:8080");
        this.internalSecret = environment.getRequiredProperty("INTERNAL_SECRET");
        this.ledgerUser = environment.getRequiredProperty("LEDGER_USER");
        this.ledgerPassword = environment.getRequiredProperty("LEDGER_PASSWORD");
        this.currency = environment.getProperty("PAYMENT_CURRENCY", "INR");
        this.retryPolicy = new RetryPolicy(
                environment.getProperty("saga.retry.max-attempts", Integer.class, 5),
                Duration.ofMillis(environment.getProperty("saga.retry.base-delay-ms", Long.class, 2000L)),
                Duration.ofMillis(environment.getProperty("saga.retry.max-delay-ms", Long.class, 300000L)));
        this.lease = Duration.ofSeconds(environment.getProperty("saga.lease-seconds", Long.class, 60L));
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
                .orElseGet(() -> {
                    enforcePolicy(request); // only for NEW payments: replays and in-flight recovery are never blocked
                    return createTransaction(request, fingerprint);
                });

        // Covers both a plain retry and the loser of a concurrent insert race (both re-read the winner's row).
        if (transaction.getRequestFingerprint() != null && !transaction.getRequestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException("Idempotency-Key '" + correlationId
                    + "' was already used with a different payment payload");
        }

        if (!transaction.getState().isExecutable()) {
            logger.info("Replay for correlationId={} returning txnId={} state={}",
                    correlationId, transaction.getId(), transaction.getState());
            PaymentResponse replay = response(transaction, correlationId, "Idempotent replay returned existing status", null, null);
            replay.setReplayed(true);
            return replay;
        }

        Transaction leased = lease(transaction.getId());
        if (leased == null) {
            logger.info("txnId={} is being processed by another executor", transaction.getId());
            return response(transaction, correlationId,
                    "Payment is being processed; retry with the same Idempotency-Key to read the outcome", null, null);
        }
        if (!leased.getState().isExecutable()) {
            store.release(leased.getId());
            PaymentResponse replay = response(leased, correlationId, "Idempotent replay returned existing status", null, null);
            replay.setReplayed(true);
            return replay;
        }
        return run(leased, true);
    }

    /** Parameter-driven admission rules. Runs BEFORE a row is created so a refused payment leaves nothing to recover. */
    private void enforcePolicy(PaymentRequest request) {
        PaymentPolicy policy;
        try {
            policy = policyProvider.current();
        } catch (PolicyProvider.PolicyUnavailableException e) {
            throw new ServiceUnavailableException("POLICY_UNAVAILABLE", "Payment policy is unavailable; please retry shortly");
        }
        if (!policy.enabled()) {
            throw new ServiceUnavailableException("PAYMENTS_DISABLED", "New payments are temporarily disabled");
        }
        if (request.getAmount().compareTo(policy.minAmount()) < 0) {
            throw new ValidationException("AMOUNT_BELOW_MINIMUM", "Amount is below the minimum of " + policy.minAmount().toPlainString());
        }
        if (request.getAmount().compareTo(policy.maxAmount()) > 0) {
            throw new ValidationException("AMOUNT_ABOVE_MAXIMUM", "Amount exceeds the maximum of " + policy.maxAmount().toPlainString());
        }
    }

    /** Recovery entry point: resumes every executable payment whose retry time has come. Returns how many ran. */
    public int recoverDue(int batchSize, Duration minAge) {
        int processed = 0;
        for (Long id : store.dueIds(batchSize, minAge)) {
            try {
                Transaction leased = lease(id);
                if (leased != null) {
                    if (leased.getState().isRecoverable()) {
                        run(leased, false);
                        processed++;
                    } else {
                        store.release(id);
                    }
                }
            } catch (RuntimeException e) {
                logger.error("Recovery of txnId={} failed; the lease will expire and it will be retried: {}", id, e.toString());
            }
        }
        return processed;
    }

    /** Atomically claims the payment and returns a fresh copy, or null if someone else holds it. */
    private Transaction lease(Long id) {
        if (!store.claim(id, lease)) {
            return null;
        }
        Transaction fresh = store.reload(id).orElse(null);
        if (fresh == null) {
            store.release(id);
        }
        return fresh;
    }

    private PaymentResponse run(Transaction txn, boolean withBalances) {
        if (txn.getState().isCompensation()) {
            return compensate(txn);
        }
        String correlationId = txn.getCorrelationId();
        logger.info("Processing payment txnId={} from={} to={} amount={} state={} attempt={}",
                txn.getId(), txn.getFromUserId(), txn.getToUserId(), txn.getAmount(), txn.getState(), txn.getAttemptCount());
        LedgerAccount from;
        LedgerAccount to;
        try {
            if (txn.getState() == TransactionState.INITIATED) {
                txn = store.transition(txn, TransactionState.POSTING, "POSTING_STARTED", null);
            }
            from = openAccount(txn.getFromUserId());
            to = openAccount(txn.getToUserId());
            postTransfer(txn, from, to);
        } catch (HttpClientErrorException rejected) {
            // Confirmed rejection: the ledger is atomic, so nothing was posted.
            return fail(txn, correlationId, describe(rejected));
        } catch (RestClientException unknown) {
            return unknownOutcome(txn, correlationId, unknown);
        }

        clearSchedule(txn);
        txn = store.transition(txn, TransactionState.COMPLETED, "LEDGER_POSTED", "journal PAYMENT:" + txn.getId());
        BigDecimal fromBalance = withBalances ? balanceOrNull(from.id()) : null;
        BigDecimal toBalance = null; // a sender must never learn the recipient's balance
        logger.info("Payment completed txnId={}", txn.getId());
        return response(txn, correlationId, "Payment completed successfully", fromBalance, toBalance);
    }

    private PaymentResponse unknownOutcome(Transaction txn, String correlationId, RestClientException cause) {
        logger.warn("Unknown ledger outcome for txnId={}: {}", txn.getId(), cause.getMessage());
        int failedAttempts = txn.getAttemptCount() + 1;
        txn.setAttemptCount(failedAttempts);
        txn.setLastError(cause.getClass().getSimpleName() + ": " + cause.getMessage());
        txn.setLeaseUntil(null);
        if (retryPolicy.exhausted(failedAttempts)) {
            txn.setNextAttemptAt(null);
            txn = store.transition(txn, TransactionState.MANUAL_REVIEW, "RETRIES_EXHAUSTED",
                    "Ledger outcome still unknown after " + failedAttempts + " attempts; verify journal PAYMENT:" + txn.getId());
            return response(txn, correlationId,
                    "Outcome unknown after repeated attempts; payment moved to manual review. No funds are assumed moved or lost.",
                    null, null);
        }
        Duration delay = retryPolicy.delayAfter(failedAttempts);
        txn.setNextAttemptAt(Instant.now().plus(delay));
        txn = store.record(txn, "RETRY_SCHEDULED", "attempt " + failedAttempts + " unknown; next in " + delay.toSeconds() + "s");
        return response(txn, correlationId,
                "Outcome unknown; retry scheduled automatically, or repeat the request with the same Idempotency-Key", null, null);
    }

    private static void clearSchedule(Transaction txn) {
        txn.setLeaseUntil(null);
        txn.setNextAttemptAt(null);
        txn.setLastError(null);
    }

    public PaymentView get(Long id) {
        return PaymentView.of(find(id));
    }

    public List<SagaEvent> events(Long id) {
        find(id);
        return store.history(id);
    }

    /**
     * Reverses a COMPLETED payment through the ledger's own idempotent reversal journal (the original journal
     * is never modified or deleted). Safe to repeat: an already-requested reversal just continues.
     */
    public PaymentView requestReversal(Long id, String reason) {
        Transaction txn = find(id);
        if (txn.getState() == TransactionState.COMPLETED) {
            txn.setCompensationReason(reason);
            txn.setAttemptCount(0);
            txn.setNextAttemptAt(null);
            txn = store.transition(txn, TransactionState.COMPENSATION_PENDING, "REVERSAL_REQUESTED", reason);
        } else if (!txn.getState().isCompensation() && txn.getState() != TransactionState.REVERSED) {
            throw new InvalidStateException("Only a COMPLETED payment can be reversed; payment " + id + " is " + txn.getState());
        }
        return PaymentView.of(runLeased(txn.getId()));
    }

    /** Operator retry of a MANUAL_REVIEW payment: resumes whichever step was stuck. The ledger is idempotent. */
    public PaymentView retryManualReview(Long id, String actor) {
        Transaction txn = find(id);
        if (txn.getState() != TransactionState.MANUAL_REVIEW) {
            throw new InvalidStateException("Payment " + id + " is " + txn.getState() + ", not MANUAL_REVIEW");
        }
        TransactionState stuckFrom = store.history(id).stream()
                .filter(e -> e.getToState() == TransactionState.MANUAL_REVIEW)
                .reduce((first, second) -> second).map(SagaEvent::getFromState).orElse(TransactionState.POSTING);
        txn.setAttemptCount(0);
        txn.setNextAttemptAt(null);
        TransactionState target = stuckFrom == TransactionState.POSTING || stuckFrom == null
                ? TransactionState.POSTING : TransactionState.COMPENSATION_PENDING;
        txn = store.transition(txn, target, "OPERATOR_RETRY", null, actor);
        return PaymentView.of(runLeased(txn.getId()));
    }

    private Transaction find(Long id) {
        return transactionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payment " + id + " not found"));
    }

    private Transaction runLeased(Long id) {
        Transaction leased = lease(id);
        if (leased == null) {
            return find(id); // another executor is already driving it
        }
        if (!leased.getState().isRecoverable()) {
            store.release(id);
            return leased;
        }
        run(leased, false);
        return find(id);
    }

    private PaymentResponse compensate(Transaction txn) {
        String correlationId = txn.getCorrelationId();
        try {
            if (txn.getState() == TransactionState.COMPENSATION_PENDING) {
                txn = store.transition(txn, TransactionState.COMPENSATING, "COMPENSATION_STARTED", null);
            }
            Long journalId = findJournalId(txn.getId());
            reverseJournal(journalId, "Reversal of payment " + txn.getId() + ": " + txn.getCompensationReason());
        } catch (HttpClientErrorException rejected) {
            // Confirmed refusal (e.g. recipient already spent the funds): needs a human decision, never silently dropped.
            clearSchedule(txn);
            txn.setLastError(describe(rejected));
            txn = store.transition(txn, TransactionState.MANUAL_REVIEW, "COMPENSATION_REJECTED", describe(rejected));
            logger.error("Reversal of txnId={} rejected by ledger: {}", txn.getId(), describe(rejected));
            return response(txn, correlationId, "Reversal rejected by the ledger; moved to manual review", null, null);
        } catch (RestClientException unknown) {
            return compensationUnknown(txn, correlationId, unknown);
        }
        clearSchedule(txn);
        txn = store.transition(txn, TransactionState.REVERSED, "LEDGER_REVERSED", "reversal of PAYMENT:" + txn.getId());
        return response(txn, correlationId, "Payment reversed", null, null);
    }

    private PaymentResponse compensationUnknown(Transaction txn, String correlationId, RestClientException cause) {
        logger.warn("Unknown reversal outcome for txnId={}: {}", txn.getId(), cause.getMessage());
        int failed = txn.getAttemptCount() + 1;
        txn.setAttemptCount(failed);
        txn.setLastError(cause.getClass().getSimpleName() + ": " + cause.getMessage());
        txn.setLeaseUntil(null);
        if (retryPolicy.exhausted(failed)) {
            txn.setNextAttemptAt(null);
            txn = store.transition(txn, TransactionState.MANUAL_REVIEW, "RETRIES_EXHAUSTED",
                    "Reversal outcome unknown after " + failed + " attempts; verify the reversal journal for PAYMENT:" + txn.getId());
            return response(txn, correlationId, "Reversal outcome unknown after repeated attempts; manual review", null, null);
        }
        Duration delay = retryPolicy.delayAfter(failed);
        txn.setNextAttemptAt(Instant.now().plus(delay));
        txn = store.transition(txn, TransactionState.COMPENSATION_PENDING, "RETRY_SCHEDULED",
                "attempt " + failed + " unknown; next in " + delay.toSeconds() + "s");
        return response(txn, correlationId, "Reversal outcome unknown; retry scheduled automatically", null, null);
    }

    public record LedgerJournal(Long id) {
    }

    private Long findJournalId(Long transactionId) {
        ResponseEntity<LedgerJournal> reply = restTemplate.exchange(
                URI.create(ledgerUrl + "/ledger/journals/by-reference/PAYMENT:" + transactionId),
                HttpMethod.GET, new HttpEntity<>(jsonHeaders(ledgerUser, ledgerPassword)), LedgerJournal.class);
        LedgerJournal journal = reply == null ? null : reply.getBody();
        if (journal == null || journal.id() == null) {
            throw new RestClientException("Ledger returned no journal for PAYMENT:" + transactionId);
        }
        return journal.id();
    }

    private void reverseJournal(Long journalId, String reason) {
        restTemplate.postForObject(URI.create(ledgerUrl + "/ledger/journals/" + journalId + "/reverse"),
                new HttpEntity<>(Map.of("reason", reason), jsonHeaders(ledgerUser, ledgerPassword)), String.class);
    }

    public record HistoryEntry(Long id, String direction, Long counterpartyId, BigDecimal amount, String state, Instant createdAt) {
    }

    /** Newest first, at most 100, from the viewpoint of {@code userId}. Internal fields (reasons, leases) are not exposed. */
    public List<HistoryEntry> getHistoryEntries(Long userId) {
        return transactionRepository.findByFromUserIdOrToUserId(userId, userId).stream()
                .sorted(java.util.Comparator.comparing(Transaction::getCreatedAt).reversed().thenComparing(Transaction::getId, java.util.Comparator.reverseOrder()))
                .limit(100)
                .map(t -> {
                    boolean sent = userId.equals(t.getFromUserId());
                    return new HistoryEntry(t.getId(), sent ? "SENT" : "RECEIVED", sent ? t.getToUserId() : t.getFromUserId(),
                            t.getAmount(), t.getState().name(), t.getCreatedAt());
                })
                .toList();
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
            return store.create(created);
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
        clearSchedule(txn);
        txn.setFailureReason(reason.length() > 250 ? reason.substring(0, 250) : reason);
        txn = store.transition(txn, TransactionState.FAILED, "LEDGER_REJECTED", reason);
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
        if (txn.getState() == TransactionState.FAILED) {
            // Customers get a clear, safe reason; the raw ledger text stays in the audit trail only.
            FailureReasons.Reason reason = FailureReasons.classify(txn.getFailureReason());
            r.setFailureCode(reason.code());
            r.setMessage(reason.message());
        }
        return r;
    }


    private HttpHeaders jsonHeaders(String user, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Secret", internalSecret);
        headers.setBasicAuth(user, password);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}

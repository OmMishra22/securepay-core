package com.securepay.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.payment.model.OutboxEvent;
import com.securepay.payment.model.PaymentEvent;
import com.securepay.payment.model.SagaEvent;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.repository.OutboxEventRepository;
import com.securepay.payment.repository.SagaEventRepository;
import com.securepay.payment.repository.TransactionRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Optional;

/**
 * Persistence of saga state. Every state change and its history row commit in ONE local transaction; no
 * remote call is ever made inside it. Illegal transitions are rejected by {@link TransactionState}.
 */
@Component
public class SagaStore {
    private final TransactionRepository transactions;
    private final SagaEventRepository events;
    private final OutboxEventRepository outbox;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public SagaStore(TransactionRepository transactions, SagaEventRepository events, OutboxEventRepository outbox,
                     ObjectMapper json, PlatformTransactionManager tm) {
        this.transactions = transactions;
        this.events = events;
        this.outbox = outbox;
        this.json = json;
        this.tx = new TransactionTemplate(tm);
    }

    public Transaction create(Transaction txn) {
        return tx.execute(status -> {
            Transaction saved = transactions.save(txn);
            events.save(new SagaEvent(saved.getId(), null, saved.getState(), "CREATED", null));
            return saved;
        });
    }

    /** Persists the new state and its history row atomically. */
    public Transaction transition(Transaction txn, TransactionState to, String step, String detail) {
        return transition(txn, to, step, detail, null);
    }

    /** Same, recording the authenticated user who caused the transition (operator actions). */
    public Transaction transition(Transaction txn, TransactionState to, String step, String detail, String actor) {
        TransactionState from = txn.getState();
        if (!from.canTransitionTo(to)) {
            throw new IllegalStateException("Illegal saga transition " + from + " -> " + to + " for txn " + txn.getId());
        }
        txn.setState(to);
        txn.setUpdatedAt(Instant.now());
        return tx.execute(status -> {
            Transaction saved = transactions.save(txn);
            events.save(new SagaEvent(saved.getId(), from, to, step, detail, actor));
            publishIfNotable(saved, to); // same transaction: the event exists if and only if the transition committed
            return saved;
        });
    }

    private static String eventTypeFor(TransactionState to) {
        return switch (to) {
            case COMPLETED -> PaymentEvent.COMPLETED;
            case FAILED -> PaymentEvent.FAILED;
            case REVERSED -> PaymentEvent.REVERSED;
            case MANUAL_REVIEW -> PaymentEvent.NEEDS_REVIEW;
            default -> null;
        };
    }

    private void publishIfNotable(Transaction txn, TransactionState to) {
        String type = eventTypeFor(to);
        if (type == null) {
            return;
        }
        String eventId = UUID.randomUUID().toString();
        PaymentEvent event = new PaymentEvent(eventId, type, txn.getId(), txn.getCorrelationId(), txn.getFromUserId(),
                txn.getToUserId(), txn.getAmount().toPlainString(), txn.getFailureReason(), Instant.now());
        try {
            outbox.save(new OutboxEvent(eventId, txn.getId(), type, json.writeValueAsString(event)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise " + type, e); // rolls the transition back: no silent event loss
        }
    }

    /** Saves changed bookkeeping (retry schedule, attempt count) and records it without changing state. */
    public Transaction record(Transaction txn, String step, String detail) {
        txn.setUpdatedAt(Instant.now());
        return tx.execute(status -> {
            Transaction saved = transactions.save(txn);
            events.save(new SagaEvent(saved.getId(), saved.getState(), saved.getState(), step, detail));
            return saved;
        });
    }

    public boolean claim(Long id, Duration lease) {
        Instant now = Instant.now();
        return transactions.claim(id, now, now.plus(lease)) == 1;
    }

    public void release(Long id) {
        transactions.release(id);
    }

    public Optional<Transaction> reload(Long id) {
        return transactions.findById(id);
    }

    public List<Long> dueIds(int limit, Duration minAge) {
        Instant now = Instant.now();
        return transactions.findDueIds(List.of(TransactionState.INITIATED, TransactionState.POSTING,
                TransactionState.COMPENSATION_PENDING, TransactionState.COMPENSATING),
                now, now.minus(minAge), PageRequest.of(0, limit));
    }

    public List<SagaEvent> history(Long transactionId) {
        return events.findByTransactionIdOrderByIdAsc(transactionId);
    }
}

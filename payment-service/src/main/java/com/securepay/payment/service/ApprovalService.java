package com.securepay.payment.service;

import com.securepay.payment.exception.ForbiddenOperationException;
import com.securepay.payment.exception.InvalidStateException;
import com.securepay.payment.exception.ResourceNotFoundException;
import com.securepay.payment.exception.ValidationException;
import com.securepay.payment.model.ApprovalRequest;
import com.securepay.payment.model.ApprovalStatus;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.repository.ApprovalRequestRepository;
import com.securepay.payment.repository.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Maker-checker for payment reversals. The maker (an operator) only files a request; nothing moves until a
 * different person with the approve permission decides. Execution reuses the saga's idempotent compensation.
 */
@Service
public class ApprovalService {
    private static final Logger log = LoggerFactory.getLogger(ApprovalService.class);

    private final ApprovalRequestRepository approvals;
    private final TransactionRepository transactions;
    private final TransactionSagaService saga;
    private final Duration expiry;

    public ApprovalService(ApprovalRequestRepository approvals, TransactionRepository transactions,
                           TransactionSagaService saga, Environment env) {
        this.approvals = approvals;
        this.transactions = transactions;
        this.saga = saga;
        this.expiry = Duration.ofHours(env.getProperty("approval.expiry-hours", Long.class, 24L));
    }

    public ApprovalRequest requestReversal(Long transactionId, String reason, String makerId, String makerName) {
        if (reason == null || reason.isBlank()) {
            throw new ValidationException("A reason is required");
        }
        Transaction txn = transactions.findById(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment " + transactionId + " not found"));
        if (txn.getState() != TransactionState.COMPLETED) {
            throw new InvalidStateException("Only a COMPLETED payment can be reversed; payment " + transactionId
                    + " is " + txn.getState());
        }
        approvals.expireOverdue(Instant.now());
        try {
            ApprovalRequest saved = approvals.saveAndFlush(new ApprovalRequest(ApprovalRequest.PAYMENT_REVERSAL,
                    transactionId, reason.trim(), makerId, makerName, Instant.now().plus(expiry)));
            log.info("Reversal requested approvalId={} txnId={} maker={}", saved.getId(), transactionId, makerName);
            return saved;
        } catch (DataIntegrityViolationException pendingAlreadyExists) {
            throw new InvalidStateException("A reversal request for payment " + transactionId + " is already pending");
        }
    }

    public ApprovalRequest approve(Long id, String checkerId, String checkerName, String note) {
        decide(id, ApprovalStatus.APPROVED, checkerId, checkerName, note);
        ApprovalRequest approved = approvals.findById(id).orElseThrow();
        try {
            saga.requestReversal(approved.getTransactionId(), "Approved reversal #" + id + ": " + approved.getReason());
        } catch (RuntimeException e) {
            approvals.markOutcome(id, ApprovalStatus.EXECUTION_FAILED, abbreviate("Execution failed: " + e.getMessage()), Instant.now());
            log.error("Approved reversal {} could not be started: {}", id, e.toString());
            throw e;
        }
        log.info("Reversal approved approvalId={} txnId={} checker={}", id, approved.getTransactionId(), checkerName);
        return approvals.findById(id).orElseThrow();
    }

    public ApprovalRequest reject(Long id, String checkerId, String checkerName, String note) {
        if (note == null || note.isBlank()) {
            throw new ValidationException("A note is required when rejecting");
        }
        decide(id, ApprovalStatus.REJECTED, checkerId, checkerName, note.trim());
        return approvals.findById(id).orElseThrow();
    }

    public List<ApprovalRequest> list(ApprovalStatus status, int size) {
        approvals.expireOverdue(Instant.now());
        PageRequest page = PageRequest.of(0, Math.min(Math.max(size, 1), 200));
        return status == null ? approvals.findAllByOrderByIdDesc(page) : approvals.findByStatusOrderByIdDesc(status, page);
    }

    public ApprovalRequest get(Long id) {
        return approvals.findById(id).orElseThrow(() -> new ResourceNotFoundException("Approval request " + id + " not found"));
    }

    private void decide(Long id, ApprovalStatus outcome, String checkerId, String checkerName, String note) {
        int won = approvals.decide(id, outcome, checkerId, checkerName, note == null ? null : note.trim(), Instant.now());
        if (won == 1) {
            return;
        }
        ApprovalRequest current = approvals.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Approval request " + id + " not found"));
        if (current.getStatus() == ApprovalStatus.PENDING && current.getMakerId().equals(checkerId)) {
            throw new ForbiddenOperationException("SELF_APPROVAL", "The maker of a request cannot decide it (maker-checker)");
        }
        if (current.getStatus() == ApprovalStatus.PENDING) { // pending but the conditional update lost: it has expired
            approvals.expireOverdue(Instant.now());
            throw new InvalidStateException("Approval request " + id + " has expired");
        }
        throw new InvalidStateException("Approval request " + id + " is already " + current.getStatus());
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}

package com.securepay.payment.model;

import java.util.Set;

/**
 * Payment saga states. The ledger posts the debit and the credit in ONE atomic journal, so the generic
 * DEBIT_PENDING / DEBITED / CREDIT_PENDING steps collapse into POSTING: there is no observable state in
 * which only one leg exists.
 *
 * <pre>
 * INITIATED -> POSTING -> COMPLETED -> COMPENSATION_PENDING -> COMPENSATING -> REVERSED
 *                 |            (any step with an unconfirmed outcome after bounded retries) -> MANUAL_REVIEW
 *                 +-> FAILED (ledger confirmed it rejected the posting; nothing was posted)
 * </pre>
 * Pure enum, no framework dependencies: transitions are enforced here, never edited freely.
 */
public enum TransactionState {
    INITIATED, POSTING, COMPLETED, FAILED, COMPENSATION_PENDING, COMPENSATING, REVERSED, MANUAL_REVIEW;

    public Set<TransactionState> allowedNext() {
        return switch (this) {
            case INITIATED -> Set.of(POSTING, FAILED);
            case POSTING -> Set.of(COMPLETED, FAILED, MANUAL_REVIEW);
            case COMPLETED -> Set.of(COMPENSATION_PENDING);
            case COMPENSATION_PENDING -> Set.of(COMPENSATING, MANUAL_REVIEW);
            case COMPENSATING -> Set.of(REVERSED, COMPENSATION_PENDING, MANUAL_REVIEW);
            // An operator resolves a stuck payment: retry the step, or record what the ledger actually shows.
            case MANUAL_REVIEW -> Set.of(POSTING, COMPENSATION_PENDING, COMPLETED, FAILED);
            case FAILED, REVERSED -> Set.of();
        };
    }

    public boolean canTransitionTo(TransactionState target) {
        return allowedNext().contains(target);
    }

    /** True while the posting step still has work to do (the worker and client retries may execute it). */
    public boolean isExecutable() {
        return this == INITIATED || this == POSTING;
    }

    /** True while the reversal step still has work to do. */
    public boolean isCompensation() {
        return this == COMPENSATION_PENDING || this == COMPENSATING;
    }

    /** States the recovery worker may resume. */
    public boolean isRecoverable() {
        return isExecutable() || isCompensation();
    }

    public boolean isTerminal() {
        return this == FAILED || this == REVERSED;
    }
}

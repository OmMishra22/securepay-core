package com.securepay.user.model;

import java.math.BigDecimal;
import java.time.Instant;

/** What a customer sees of their own funding request: no staff names, no other customers. */
public record CustomerFundingView(Long id, BigDecimal amount, String reason, String status, String decisionNote,
                                  Instant createdAt, Instant decidedAt, Instant postedAt, Instant expiresAt) {
    public static CustomerFundingView of(FundingRequest f) {
        return new CustomerFundingView(f.getId(), f.getAmount(), f.getReason(), f.getStatus().name(), f.getDecisionNote(),
                f.getCreatedAt(), f.getDecidedAt(), f.getPostedAt(), f.getExpiresAt());
    }

    public static CustomerFundingView from(FundingView v) {
        return new CustomerFundingView(v.id(), v.amount(), v.reason(), v.status(), v.decisionNote(),
                v.createdAt(), v.decidedAt(), v.postedAt(), v.expiresAt());
    }
}

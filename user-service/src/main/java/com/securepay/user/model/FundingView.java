package com.securepay.user.model;

import java.math.BigDecimal;
import java.time.Instant;

public record FundingView(Long id, Long customerId, String customerName, BigDecimal amount, String reason, String status,
                          String maker, String checker, String decisionNote, Instant createdAt, Instant decidedAt,
                          Instant postedAt, Instant expiresAt) {
    public static FundingView of(FundingRequest f, String customerName) {
        return new FundingView(f.getId(), f.getCustomerId(), customerName, f.getAmount(), f.getReason(), f.getStatus().name(),
                f.getMakerName(), f.getCheckerName(), f.getDecisionNote(), f.getCreatedAt(), f.getDecidedAt(), f.getPostedAt(), f.getExpiresAt());
    }
}

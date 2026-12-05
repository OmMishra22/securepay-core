package com.securepay.payment.model;

import java.time.Instant;

public record ApprovalView(Long id, String requestType, Long transactionId, String reason, String status, String maker,
                           String checker, String decisionNote, Instant createdAt, Instant decidedAt, Instant expiresAt) {
    public static ApprovalView of(ApprovalRequest a) {
        return new ApprovalView(a.getId(), a.getRequestType(), a.getTransactionId(), a.getReason(), a.getStatus().name(),
                a.getMakerName(), a.getCheckerName(), a.getDecisionNote(), a.getCreatedAt(), a.getDecidedAt(), a.getExpiresAt());
    }
}

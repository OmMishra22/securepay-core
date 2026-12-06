package com.securepay.payment.controller;

import com.securepay.payment.model.*;
import java.util.List;
import com.securepay.payment.service.ApprovalService;
import com.securepay.payment.service.TransactionSagaService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/payments")
public class PaymentController {

    private final TransactionSagaService sagaService;
    private final ApprovalService approvalService;

    public PaymentController(TransactionSagaService sagaService, ApprovalService approvalService) {
        this.sagaService = sagaService;
        this.approvalService = approvalService;
    }

    private static String name(Jwt jwt) {
        String n = jwt.getClaimAsString("username");
        return n == null ? jwt.getSubject() : n;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PAYMENT_CREATE_OWN') and @ownership.owns(authentication, #request.fromUserId)")
    public ResponseEntity<PaymentResponse> createPayment(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PaymentRequest request) {
        PaymentResponse response = sagaService.processPayment(request, idempotencyKey);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok().header("Idempotency-Key", response.getCorrelationId());
        if (response.isReplayed()) {
            builder.header("Idempotent-Replay", "true");
        }
        return builder.body(response);
    }

    @GetMapping("/{id:\\d+}")
    @PreAuthorize("hasAuthority('PAYMENT_READ_ANY')")
    public PaymentView get(@PathVariable Long id) {
        return sagaService.get(id);
    }

    @GetMapping("/{id:\\d+}/events")
    @PreAuthorize("hasAuthority('PAYMENT_READ_ANY')")
    public List<SagaEvent> events(@PathVariable Long id) {
        return sagaService.events(id);
    }

    /** Maker step: files a reversal request. Nothing is reversed until a different approver approves it. */
    @PostMapping("/{id:\\d+}/reverse")
    @PreAuthorize("hasAuthority('PAYMENT_REVERSE_REQUEST')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApprovalView reverse(@PathVariable Long id, @Valid @RequestBody ReversalRequest request,
                                @AuthenticationPrincipal Jwt jwt) {
        return ApprovalView.of(approvalService.requestReversal(id, request.reason(), jwt.getSubject(), name(jwt)));
    }

    @GetMapping("/approvals")
    @PreAuthorize("hasAnyAuthority('PAYMENT_REVERSE_REQUEST', 'PAYMENT_REVERSE_APPROVE')")
    public List<ApprovalView> approvals(@RequestParam(required = false) ApprovalStatus status,
                                        @RequestParam(defaultValue = "50") int size) {
        return approvalService.list(status, size).stream().map(ApprovalView::of).toList();
    }

    /** Checker step. The decider must differ from the maker (enforced in the database update itself). */
    @PostMapping("/approvals/{approvalId:\\d+}/approve")
    @PreAuthorize("hasAuthority('PAYMENT_REVERSE_APPROVE')")
    public ApprovalView approve(@PathVariable Long approvalId, @Valid @RequestBody(required = false) DecisionRequest body,
                                @AuthenticationPrincipal Jwt jwt) {
        return ApprovalView.of(approvalService.approve(approvalId, jwt.getSubject(), name(jwt), body == null ? null : body.note()));
    }

    @PostMapping("/approvals/{approvalId:\\d+}/reject")
    @PreAuthorize("hasAuthority('PAYMENT_REVERSE_APPROVE')")
    public ApprovalView reject(@PathVariable Long approvalId, @Valid @RequestBody DecisionRequest body,
                               @AuthenticationPrincipal Jwt jwt) {
        return ApprovalView.of(approvalService.reject(approvalId, jwt.getSubject(), name(jwt), body.note()));
    }

    @PostMapping("/{id:\\d+}/manual-review/retry")
    @PreAuthorize("hasAuthority('SAGA_MANUAL_RETRY')")
    public PaymentView retryManualReview(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return sagaService.retryManualReview(id, name(jwt));
    }

    @GetMapping("/history/{userId}")
    @PreAuthorize("hasAuthority('PAYMENT_READ_ANY') or (hasAuthority('PAYMENT_READ_OWN') and @ownership.owns(authentication, #userId))")
    public ResponseEntity<String> getHistory(@PathVariable Long userId) {
        return ResponseEntity.ok(sagaService.getHistory(userId));
    }

    @GetMapping("/user/{userId}")
    @PreAuthorize("hasAuthority('PAYMENT_READ_OWN') and @ownership.owns(authentication, #userId)")
    public ResponseEntity<java.util.List<TransactionSagaService.HistoryEntry>> getHistoryEntries(@PathVariable Long userId) {
        return ResponseEntity.ok(sagaService.getHistoryEntries(userId));
    }
}

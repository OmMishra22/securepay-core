package com.securepay.payment.controller;

import com.securepay.payment.model.*;
import java.util.List;
import com.securepay.payment.service.TransactionSagaService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/payments")
public class PaymentController {

    private final TransactionSagaService sagaService;

    public PaymentController(TransactionSagaService sagaService) {
        this.sagaService = sagaService;
    }

    @PostMapping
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
    public PaymentView get(@PathVariable Long id) {
        return sagaService.get(id);
    }

    @GetMapping("/{id:\\d+}/events")
    public List<SagaEvent> events(@PathVariable Long id) {
        return sagaService.events(id);
    }

    @PostMapping("/{id:\\d+}/reverse")
    public PaymentView reverse(@PathVariable Long id, @Valid @RequestBody ReversalRequest request) {
        return sagaService.requestReversal(id, request.reason());
    }

    @PostMapping("/{id:\\d+}/manual-review/retry")
    public PaymentView retryManualReview(@PathVariable Long id) {
        return sagaService.retryManualReview(id);
    }

    @GetMapping("/history/{userId}")
    public ResponseEntity<String> getHistory(@PathVariable Long userId) {
        return ResponseEntity.ok(sagaService.getHistory(userId));
    }
}

package com.securepay.payment.controller;

import com.securepay.payment.model.PaymentRequest;
import com.securepay.payment.model.PaymentResponse;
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
    public ResponseEntity<PaymentResponse> createPayment(@Valid @RequestBody PaymentRequest request) {
        return ResponseEntity.ok(sagaService.processPayment(request));
    }

    @GetMapping("/history/{userId}")
    public ResponseEntity<String> getHistory(@PathVariable Long userId) {
        return ResponseEntity.ok(sagaService.getHistory(userId));
    }
}

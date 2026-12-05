package com.securepay.payment.reconciliation;

import com.securepay.payment.reconciliation.PaymentReconciliationService.RunInProgressException;
import com.securepay.payment.reconciliation.PaymentReconciliationService.RunView;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/payments/reconciliation")
public class PaymentReconciliationController {
    private final PaymentReconciliationService service;

    public PaymentReconciliationController(PaymentReconciliationService service) {
        this.service = service;
    }

    @PostMapping("/runs")
    @PreAuthorize("hasAuthority('RECONCILIATION_RUN')")
    public ResponseEntity<?> run(Authentication authentication) {
        try {
            return ResponseEntity.ok(service.run(authentication.getName()));
        } catch (RunInProgressException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(java.util.Map.of("errorCode", "RUN_IN_PROGRESS", "message", e.getMessage()));
        }
    }

    @GetMapping("/runs")
    @PreAuthorize("hasAuthority('RECONCILIATION_READ')")
    public List<RunView> recent(@RequestParam(defaultValue = "20") int limit) {
        return service.recentRuns(limit);
    }

    @GetMapping("/runs/{id:\\d+}")
    @PreAuthorize("hasAuthority('RECONCILIATION_READ')")
    public ResponseEntity<RunView> get(@PathVariable long id) {
        return service.find(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
}

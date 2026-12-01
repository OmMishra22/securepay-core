package com.securepay.ledger.controller;

import com.securepay.ledger.dto.LegacyEntryRequest;
import com.securepay.ledger.dto.LegacyEntryView;
import com.securepay.ledger.service.LedgerService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Deprecated single-sided API kept for existing callers (payment-service, user-service).
 * Backed by balanced journals; use {@link JournalController} for new integrations.
 */
@RestController
@RequestMapping("/ledger")
public class LedgerController {

    private final LedgerService ledgerService;

    public LedgerController(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @Deprecated
    @PostMapping("/debit")
    public ResponseEntity<String> debit(@Valid @RequestBody LegacyEntryRequest request,
                                        @RequestHeader("X-Internal-Secret") String secret) {
        ledgerService.validateSecret(secret);
        ledgerService.debit(request);
        return ResponseEntity.ok("DEBIT_OK");
    }

    @Deprecated
    @PostMapping("/credit")
    public ResponseEntity<String> credit(@Valid @RequestBody LegacyEntryRequest request,
                                         @RequestHeader("X-Internal-Secret") String secret) {
        ledgerService.validateSecret(secret);
        ledgerService.credit(request);
        return ResponseEntity.ok("CREDIT_OK");
    }

    @Deprecated
    @PostMapping("/reverse")
    public ResponseEntity<String> reverse(@Valid @RequestBody LegacyEntryRequest request,
                                          @RequestHeader("X-Internal-Secret") String secret) {
        ledgerService.validateSecret(secret);
        ledgerService.reverse(request);
        return ResponseEntity.ok("REVERSE_OK");
    }

    @Deprecated
    @GetMapping("/history/{userId}")
    public ResponseEntity<List<LegacyEntryView>> history(@PathVariable Long userId,
                                                         @RequestHeader("X-Internal-Secret") String secret) {
        ledgerService.validateSecret(secret);
        return ResponseEntity.ok(ledgerService.getHistory(userId));
    }
}

package com.securepay.ledger.reconciliation;

import com.securepay.ledger.exception.NotFoundException;
import com.securepay.ledger.reconciliation.ReconciliationService.RunView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/ledger/reconciliation")
public class ReconciliationController {
    private final ReconciliationService service;

    public ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    /** Starts an integrity check now. Read-only against the ledger; the run and its findings are stored. */
    @PostMapping("/runs")
    @PreAuthorize("hasAuthority('RECONCILIATION_RUN')")
    public ResponseEntity<RunView> run(Authentication authentication) {
        return ResponseEntity.ok(service.run(authentication.getName()));
    }

    @GetMapping("/runs")
    @PreAuthorize("hasAuthority('RECONCILIATION_READ')")
    public List<RunView> recent(@RequestParam(defaultValue = "20") int limit) {
        return service.recentRuns(limit);
    }

    @GetMapping("/runs/{id}")
    @PreAuthorize("hasAuthority('RECONCILIATION_READ')")
    public RunView get(@PathVariable long id) {
        return service.find(id).orElseThrow(() -> new NotFoundException("Reconciliation run " + id + " not found"));
    }
}

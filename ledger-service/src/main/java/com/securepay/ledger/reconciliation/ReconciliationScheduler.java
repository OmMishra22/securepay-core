package com.securepay.ledger.reconciliation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "reconciliation.schedule.enabled", havingValue = "true", matchIfMissing = true)
public class ReconciliationScheduler {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationScheduler.class);
    private final ReconciliationService service;

    public ReconciliationScheduler(ReconciliationService service) {
        this.service = service;
    }

    @Scheduled(initialDelayString = "${reconciliation.schedule.initial-delay-ms}", fixedDelayString = "${reconciliation.schedule.interval-ms}")
    public void run() {
        try {
            ReconciliationService.RunView r = service.run("SCHEDULER");
            if ("OK".equals(r.status())) {
                log.info("Ledger reconciliation run {} OK ({} journals, {} accounts)", r.id(), r.journalsChecked(), r.accountsChecked());
            } else {
                log.error("LEDGER RECONCILIATION run {} found {} discrepancies", r.id(), r.findingCount());
            }
        } catch (Exception e) {
            log.error("Ledger reconciliation run failed to execute", e);
        }
    }
}

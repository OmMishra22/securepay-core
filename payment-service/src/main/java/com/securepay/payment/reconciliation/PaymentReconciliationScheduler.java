package com.securepay.payment.reconciliation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "reconciliation.schedule.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentReconciliationScheduler {
    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationScheduler.class);
    private final PaymentReconciliationService service;

    public PaymentReconciliationScheduler(PaymentReconciliationService service) {
        this.service = service;
    }

    @Scheduled(initialDelayString = "${reconciliation.schedule.initial-delay-ms}", fixedDelayString = "${reconciliation.schedule.interval-ms}")
    public void run() {
        try {
            var r = service.run("SCHEDULER");
            if ("DISCREPANCIES".equals(r.status())) {
                log.error("PAYMENT RECONCILIATION run {} found {} discrepancies", r.id(), r.findingCount());
            } else {
                log.info("Payment reconciliation run {} {} ({} payments, {} unverified)", r.id(), r.status(), r.paymentsChecked(), r.unverified());
            }
        } catch (PaymentReconciliationService.RunInProgressException e) {
            log.info("Skipping scheduled reconciliation: another run is in progress");
        } catch (Exception e) {
            log.error("Payment reconciliation run failed to execute", e);
        }
    }
}

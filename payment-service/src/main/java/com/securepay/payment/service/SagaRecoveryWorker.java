package com.securepay.payment.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Periodically resumes payments left in INITIATED/POSTING (crash, timeout, unknown ledger outcome). */
@Component
@ConditionalOnProperty(name = "saga.recovery.enabled", havingValue = "true", matchIfMissing = true)
public class SagaRecoveryWorker {
    private static final Logger logger = LoggerFactory.getLogger(SagaRecoveryWorker.class);

    private final TransactionSagaService saga;
    private final int batchSize;
    private final Duration minAge;

    public SagaRecoveryWorker(TransactionSagaService saga,
                              @Value("${saga.recovery.batch-size:20}") int batchSize,
                              @Value("${saga.recovery.min-age-seconds:15}") long minAgeSeconds) {
        this.saga = saga;
        this.batchSize = batchSize;
        this.minAge = Duration.ofSeconds(minAgeSeconds);
    }

    @Scheduled(fixedDelayString = "${saga.recovery.interval-ms:5000}", initialDelayString = "${saga.recovery.interval-ms:5000}")
    public void recover() {
        int n = saga.recoverDue(batchSize, minAge);
        if (n > 0) {
            logger.info("Saga recovery processed {} payment(s)", n);
        }
    }
}

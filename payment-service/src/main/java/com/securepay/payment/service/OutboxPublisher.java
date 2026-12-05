package com.securepay.payment.service;

import com.securepay.payment.model.OutboxEvent;
import com.securepay.payment.repository.OutboxEventRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Relays committed outbox rows to Kafka in id order. A row is marked published only after the broker acknowledged
 * it (acks=all + idempotent producer), so a crash can cause a duplicate delivery but never a lost event. On the first
 * failure the batch stops so per-payment ordering is preserved; consumers deduplicate by eventId.
 */
@Component
@ConditionalOnProperty(name = "outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final long ackTimeoutSeconds;

    public OutboxPublisher(OutboxEventRepository outbox, KafkaTemplate<String, String> kafka,
                           @Value("${outbox.topic:payments.events}") String topic,
                           @Value("${outbox.ack-timeout-seconds:10}") long ackTimeoutSeconds) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.topic = topic;
        this.ackTimeoutSeconds = ackTimeoutSeconds;
    }

    @Scheduled(fixedDelayString = "${outbox.interval-ms:1000}", initialDelayString = "${outbox.interval-ms:1000}")
    public void tick() {
        try {
            publishPending();
        } catch (RuntimeException e) {
            log.error("Outbox publish cycle failed: {}", e.toString());
        }
    }

    /** @return number of events published in this cycle */
    public int publishPending() {
        List<OutboxEvent> batch = outbox.findTop100ByPublishedAtIsNullOrderByIdAsc();
        int published = 0;
        for (OutboxEvent e : batch) {
            try {
                ProducerRecord<String, String> record = new ProducerRecord<>(topic, String.valueOf(e.getAggregateId()), e.getPayload());
                record.headers().add("eventId", e.getEventId().getBytes(StandardCharsets.UTF_8));
                record.headers().add("eventType", e.getEventType().getBytes(StandardCharsets.UTF_8));
                kafka.send(record).get(ackTimeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return published;
            } catch (Exception ex) {
                String msg = ex.getClass().getSimpleName() + ": " + ex.getMessage();
                outbox.recordFailure(e.getId(), msg.length() > 300 ? msg.substring(0, 300) : msg);
                log.warn("Outbox event {} not delivered (attempt {}): {}", e.getEventId(), e.getAttempts() + 1, msg);
                return published; // keep order: do not skip ahead of an undelivered event
            }
            outbox.markPublished(e.getId(), Instant.now());
            published++;
        }
        return published;
    }
}

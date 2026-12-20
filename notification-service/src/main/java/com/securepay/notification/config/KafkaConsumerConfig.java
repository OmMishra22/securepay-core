package com.securepay.notification.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Failure policy for the payment-event consumer. A transient failure (database briefly down) is retried with a fixed
 * back-off and, if it persists, the record is parked on "&lt;topic&gt;.DLT" so one bad message cannot block the
 * partition forever. Unreadable messages are not retried at all. Nothing is dropped silently: the DLT keeps them.
 */
@Configuration
public class KafkaConsumerConfig {

    @Bean
    public NewTopic paymentEventsDeadLetterTopic(@Value("${notification.consumer.topic}") String topic) {
        return TopicBuilder.name(topic + ".DLT").partitions(1).replicas(1).build();
    }

    /**
     * Declared here as well as in user-service (same partition count): whichever service starts first creates the
     * topic correctly. Without this the consumer's own metadata request auto-creates it with ONE partition, user-service
     * then raises it to three, and a consumer only notices new partitions at its next metadata refresh, so events on the
     * new partitions would sit unread for minutes.
     */
    @Bean
    public NewTopic accountEventsTopic(@Value("${notification.consumer.account-topic}") String topic,
                                       @Value("${notification.consumer.account-topic-partitions:3}") int partitions) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
    }

    @Bean
    public NewTopic accountEventsDeadLetterTopic(@Value("${notification.consumer.account-topic}") String topic) {
        return TopicBuilder.name(topic + ".DLT").partitions(1).replicas(1).build();
    }

    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> template,
                                                @Value("${notification.consumer.retry-interval-ms}") long intervalMs,
                                                @Value("${notification.consumer.max-retries}") long maxRetries) {
        // partition -1: let the producer choose, so the DLT needs no matching partition count
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(record.topic() + ".DLT", -1));
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(intervalMs, maxRetries));
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }
}

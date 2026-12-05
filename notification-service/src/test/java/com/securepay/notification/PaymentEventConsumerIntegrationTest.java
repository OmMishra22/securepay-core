package com.securepay.notification;

import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.repository.NotificationRepository;
import com.securepay.notification.repository.ProcessedEventRepository;
import com.securepay.notification.service.PaymentEventHandler;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real MySQL + real Kafka: events become notifications exactly once, and poison messages cannot block the stream. */
@Testcontainers
@SpringBootTest(properties = {"notification.consumer.retry-interval-ms=200", "notification.consumer.max-retries=2"})
class PaymentEventConsumerIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.4.0"));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired NotificationRepository notifications;
    @Autowired ProcessedEventRepository processed;
    @Autowired PaymentEventHandler handler;

    private static String event(String id, String type, long txn, long from, long to) {
        return "{\"eventId\":\"" + id + "\",\"type\":\"" + type + "\",\"transactionId\":" + txn + ",\"fromUserId\":" + from
                + ",\"toUserId\":" + to + ",\"amount\":\"25.00\",\"unknownFutureField\":true}";
    }

    @Test
    void completedPaymentNotifiesBothPartiesExactlyOnceEvenWhenRedelivered() {
        String id = UUID.randomUUID().toString();
        String payload = event(id, "PAYMENT_COMPLETED", 501, 7001, 7002);
        kafka.send("payments.events", "501", payload);
        kafka.send("payments.events", "501", payload); // duplicate delivery of the very same event

        await().atMost(Duration.ofSeconds(30)).until(() -> notifications.countByEventId(id) >= 2);
        // give the duplicate time to be (wrongly) applied if dedup were broken
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(10)).until(() -> true);

        assertThat(notifications.countByEventId(id)).isEqualTo(2);
        assertThat(processed.existsById(id)).isTrue();
        List<NotificationEvent> sender = notifications.findTop100ByUserIdOrderByCreatedAtDescIdDesc(7001L);
        List<NotificationEvent> receiver = notifications.findTop100ByUserIdOrderByCreatedAtDescIdDesc(7002L);
        assertThat(sender).extracting(NotificationEvent::getMessage).anyMatch(m -> m.contains("completed"));
        assertThat(receiver).extracting(NotificationEvent::getMessage).anyMatch(m -> m.contains("received 25.00"));
    }

    @Test
    void poisonMessageGoesToDeadLetterTopicAndDoesNotBlockLaterEvents() {
        String garbage = "this is not json " + UUID.randomUUID();
        kafka.send("payments.events", "9", garbage);
        String id = UUID.randomUUID().toString();
        kafka.send("payments.events", "9", event(id, "PAYMENT_FAILED", 502, 7003, 7004));

        await().atMost(Duration.ofSeconds(30)).until(() -> notifications.countByEventId(id) == 1);
        assertThat(notifications.findTop100ByUserIdOrderByCreatedAtDescIdDesc(7003L)).hasSize(1);
        assertThat(notifications.findTop100ByUserIdOrderByCreatedAtDescIdDesc(7004L)).isEmpty(); // receiver not told about a failure

        assertThat(drainDeadLetters()).contains(garbage);
    }

    @Test
    void handlerIgnoresUnknownTypesAndRejectsMalformedEvents() {
        String id = UUID.randomUUID().toString();
        assertThat(handler.handle(event(id, "SOMETHING_NEW", 503, 1, 2))).isFalse();
        assertThat(notifications.countByEventId(id)).isZero();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> handler.handle("{\"type\":\"PAYMENT_COMPLETED\"}"));
    }

    private List<String> drainDeadLetters() {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-reader-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<String> values = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(p)) {
            c.subscribe(List.of("payments.events.DLT"));
            long deadline = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < deadline && values.isEmpty()) {
                for (ConsumerRecord<String, String> r : c.poll(Duration.ofMillis(500))) {
                    values.add(r.value());
                }
            }
        }
        return values;
    }
}

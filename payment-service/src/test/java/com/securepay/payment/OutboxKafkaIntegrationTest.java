package com.securepay.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.payment.model.PaymentRequest;
import com.securepay.payment.repository.OutboxEventRepository;
import com.securepay.payment.service.OutboxPublisher;
import com.securepay.payment.service.PaymentPolicy;
import com.securepay.payment.service.PolicyProvider;
import com.securepay.payment.service.TransactionSagaService;
import com.securepay.payment.service.TransactionSagaService.LedgerAccount;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Real MySQL + real Kafka: a committed payment produces exactly one event on the topic, keyed by transaction id. */
@Testcontainers
@SpringBootTest(properties = {"saga.recovery.enabled=false", "reconciliation.schedule.enabled=false", "outbox.interval-ms=3600000", "INTERNAL_SECRET=test-secret",
        "LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw"})
class OutboxKafkaIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0").withCommand("mysqld", "--log-bin-trust-function-creators=1");   // lets the non-SUPER test user create the immutability triggers
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.4.0"));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @MockBean RestTemplate rest;
    @MockBean PolicyProvider policy;
    @Autowired TransactionSagaService saga;
    @Autowired OutboxPublisher publisher;
    @Autowired OutboxEventRepository outbox;
    @Autowired ObjectMapper json;

    @BeforeEach
    void stubs() {
        reset(rest);
        when(policy.current()).thenReturn(new PaymentPolicy(true, new BigDecimal("0.01"), new BigDecimal("100000")));
        when(rest.postForObject(argThat((URI u) -> u != null && u.getPath().equals("/ledger/accounts")), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(new LedgerAccount(11L, BigDecimal.ZERO));
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(LedgerAccount.class)))
                .thenReturn(ResponseEntity.ok(new LedgerAccount(11L, BigDecimal.TEN)));
    }

    private List<ConsumerRecord<String, String>> drain(String group) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, group);
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(p)) {
            c.subscribe(List.of("payments.events"));
            long deadline = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < deadline && out.isEmpty()) {
                c.poll(Duration.ofMillis(500)).forEach(out::add);
            }
            c.poll(Duration.ofMillis(500)).forEach(out::add); // catch stragglers
        }
        return out;
    }

    @Test
    void committedPaymentIsPublishedOnceToKafkaAndMarkedPublished() throws Exception {
        PaymentRequest req = new PaymentRequest();
        req.setFromUserId(1L);
        req.setToUserId(2L);
        req.setAmount(new BigDecimal("42.50"));
        var response = saga.processPayment(req, "kafka-" + UUID.randomUUID());
        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        assertThat(outbox.countByPublishedAtIsNull()).isGreaterThanOrEqualTo(1);

        assertThat(publisher.publishPending()).isGreaterThanOrEqualTo(1);
        assertThat(outbox.countByPublishedAtIsNull()).isZero();
        assertThat(publisher.publishPending()).as("nothing is published twice").isZero();

        List<ConsumerRecord<String, String>> records = drain("it-" + UUID.randomUUID());
        assertThat(records).hasSize(1);
        ConsumerRecord<String, String> rec = records.get(0);
        assertThat(rec.key()).isEqualTo(String.valueOf(response.getTransactionId()));
        JsonNode body = json.readTree(rec.value());
        assertThat(body.get("type").asText()).isEqualTo("PAYMENT_COMPLETED");
        assertThat(body.get("amount").asText()).isEqualTo("42.5000");
        assertThat(new String(rec.headers().lastHeader("eventId").value(), StandardCharsets.UTF_8))
                .isEqualTo(body.get("eventId").asText());
    }
}

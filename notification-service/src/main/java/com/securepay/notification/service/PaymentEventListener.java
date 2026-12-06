package com.securepay.notification.service;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class PaymentEventListener {
    private final PaymentEventHandler handler;

    public PaymentEventListener(PaymentEventHandler handler) {
        this.handler = handler;
    }

    @KafkaListener(id = "payment-events", groupId = "${spring.kafka.consumer.group-id}", topics = "${notification.consumer.topic}",
            autoStartup = "${notification.consumer.enabled:true}")
    public void onMessage(String payload) {
        handler.handle(payload); // offset is committed only after the transaction in handle() commits
    }
}

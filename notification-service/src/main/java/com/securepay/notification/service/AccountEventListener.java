package com.securepay.notification.service;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class AccountEventListener {
    private final AccountEventHandler handler;

    public AccountEventListener(AccountEventHandler handler) {
        this.handler = handler;
    }

    @KafkaListener(id = "account-events", groupId = "${spring.kafka.consumer.group-id}", topics = "${notification.consumer.account-topic}",
            autoStartup = "${notification.consumer.enabled:true}")
    public void onMessage(String payload) {
        handler.handle(payload); // offset is committed only after the transaction in handle() commits
    }
}

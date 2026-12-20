package com.securepay.notification.service;

import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Looks up where to send mail for a customer. auth-service owns the address and whether its owner has proved they
 * control it: events carry only ids, so personal data never travels through Kafka, and an unverified address comes
 * back empty, so nothing is ever mailed to it. Guarded by the shared internal secret, never routed publicly.
 */
@Component
public class ContactClient {
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record Contact(String name, String email) {
    }

    private final RestClient client;
    private final String secret;

    public ContactClient(@Value("${notification.email.auth-service-url:http://auth-service:8080}") String baseUrl,
                         @Value("${INTERNAL_SECRET:}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.secret = secret;
    }

    /** @return empty when the customer no longer exists; throws on any other failure so the send is retried. */
    public Optional<Contact> find(Long userId) {
        if (secret.isBlank()) throw new IllegalStateException("INTERNAL_SECRET is not configured");
        try {
            return Optional.ofNullable(client.get().uri("/internal/users/by-customer/{id}/contact", userId)
                    .header("X-Internal-Secret", secret).retrieve().body(Contact.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }
}

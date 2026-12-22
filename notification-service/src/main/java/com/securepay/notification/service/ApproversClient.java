package com.securepay.notification.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Asks auth-service who may decide a request (confirmed addresses of active users holding the approval permission,
 * minus the requester). Guarded by the shared internal secret. Failures throw so the send is retried.
 */
@Component
public class ApproversClient {
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record Approvers(List<String> emails) {
    }

    private final RestClient client;
    private final String secret;

    public ApproversClient(@Value("${notification.email.auth-service-url:http://auth-service:8080}") String baseUrl,
                           @Value("${INTERNAL_SECRET:}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.secret = secret;
    }

    public List<String> find(String permission, Long excludeUserId) {
        if (secret.isBlank()) throw new IllegalStateException("INTERNAL_SECRET is not configured");
        Approvers a = client.get().uri(b -> {
            var u = b.path("/internal/approvers").queryParam("permission", permission);
            if (excludeUserId != null) u = u.queryParam("excludeUserId", excludeUserId);
            return u.build();
        }).header("X-Internal-Secret", secret).retrieve().body(Approvers.class);
        return a == null || a.emails() == null ? List.of() : a.emails();
    }
}

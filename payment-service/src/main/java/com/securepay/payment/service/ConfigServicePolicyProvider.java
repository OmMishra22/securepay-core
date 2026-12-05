package com.securepay.payment.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Reads the 'payment' module from config-service and caches it briefly. If the config service becomes unreachable the
 * last known good policy keeps being used (parameters change rarely and only by approval). If no policy was EVER
 * loaded, new payments are refused (fail closed): we never fall back to made-up limits.
 */
@Component
public class ConfigServicePolicyProvider implements PolicyProvider {
    private static final Logger log = LoggerFactory.getLogger(ConfigServicePolicyProvider.class);

    record Entry(String key, String value, String type, long version) {
    }

    private final RestTemplate rest;
    private final String url;
    private final String secret;
    private final Duration ttl;
    private volatile PaymentPolicy cached;
    private volatile Instant fetchedAt = Instant.EPOCH;

    public ConfigServicePolicyProvider(RestTemplate rest, Environment env) {
        this.rest = rest;
        this.url = env.getProperty("CONFIG_URL", "http://config-service:8080");
        this.secret = env.getRequiredProperty("INTERNAL_SECRET");
        this.ttl = Duration.ofSeconds(env.getProperty("policy.cache-seconds", Long.class, 30L));
    }

    @Override
    public PaymentPolicy current() {
        PaymentPolicy policy = cached;
        if (policy != null && Instant.now().isBefore(fetchedAt.plus(ttl))) {
            return policy;
        }
        try {
            PaymentPolicy fresh = fetch();
            cached = fresh;
            fetchedAt = Instant.now();
            return fresh;
        } catch (RuntimeException e) {
            if (policy != null) {
                log.warn("config-service unreachable; using last known payment policy: {}", e.toString());
                return policy;
            }
            throw new PolicyUnavailableException("Payment policy is not available yet; refusing new payments", e);
        }
    }

    private PaymentPolicy fetch() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Secret", secret);
        List<Entry> entries = rest.exchange(URI.create(url + "/internal/config/payment"), HttpMethod.GET,
                new HttpEntity<>(headers), new ParameterizedTypeReference<List<Entry>>() { }).getBody();
        if (entries == null) {
            throw new IllegalStateException("empty policy response");
        }
        return new PaymentPolicy(
                Boolean.parseBoolean(value(entries, "payment.enabled")),
                new BigDecimal(value(entries, "payment.min-amount")),
                new BigDecimal(value(entries, "payment.max-amount")));
    }

    private static String value(List<Entry> entries, String key) {
        return entries.stream().filter(e -> key.equals(e.key())).map(Entry::value).findFirst()
                .orElseThrow(() -> new IllegalStateException("missing parameter " + key));
    }
}

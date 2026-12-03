package com.securepay.user.service;

import com.securepay.user.exception.ConflictException;
import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.exception.ValidationException;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * The only place that talks to ledger-service. Failures are translated, never swallowed:
 * a ledger problem is an error (4xx -> 400/409, anything else -> 503), not a zero balance.
 */
@Component
public class LedgerClient {

    public record LedgerAccount(Long id, BigDecimal balance) {
    }

    public static final String SYSTEM_EXTERNAL = "SYSTEM:EXTERNAL";

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String user;
    private final String password;
    private final String secret;
    private final String currency;

    public LedgerClient(RestTemplate restTemplate, Environment env) {
        this.restTemplate = restTemplate;
        this.baseUrl = env.getProperty("LEDGER_URL", "http://ledger-service:8080");
        this.user = env.getProperty("LEDGER_USER", "ledger");
        this.password = env.getProperty("LEDGER_PASSWORD", "ledger-password");
        this.secret = env.getProperty("INTERNAL_SECRET", "secret-key");
        this.currency = env.getProperty("PAYMENT_CURRENCY", "INR");
    }

    public static String ownerRef(Long userId) {
        return "USER:" + userId;
    }

    /** Idempotent open-or-get; the returned view carries the current balance projection. */
    public LedgerAccount openAccount(String ownerRef, boolean system) {
        Map<String, Object> body = Map.of("ownerRef", ownerRef, "currency", currency,
                "type", system ? "SYSTEM" : "CUSTOMER");
        try {
            LedgerAccount account = restTemplate.postForObject(URI.create(baseUrl + "/ledger/accounts"),
                    new HttpEntity<>(body, headers()), LedgerAccount.class);
            if (account == null || account.id() == null) {
                throw new ServiceUnavailableException("Ledger returned no account for " + ownerRef);
            }
            return account;
        } catch (RuntimeException e) {
            throw translate(e);
        }
    }

    /** One atomic balanced journal: debit one account, credit another, same amount. Idempotent on reference. */
    public void transfer(String reference, String type, String description,
                         Long debitAccountId, Long creditAccountId, BigDecimal amount) {
        Map<String, Object> body = Map.of(
                "reference", reference,
                "type", type,
                "currency", currency,
                "description", description,
                "lines", List.of(
                        Map.of("accountId", debitAccountId, "direction", "DEBIT", "amount", amount),
                        Map.of("accountId", creditAccountId, "direction", "CREDIT", "amount", amount)));
        try {
            restTemplate.postForObject(URI.create(baseUrl + "/ledger/journals"),
                    new HttpEntity<>(body, headers()), String.class);
        } catch (RuntimeException e) {
            throw translate(e);
        }
    }

    private HttpHeaders headers() {
        HttpHeaders h = new HttpHeaders();
        h.setBasicAuth(user, password);
        h.set("X-Internal-Secret", secret);
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    static RuntimeException translate(RuntimeException e) {
        if (e instanceof ServiceUnavailableException) {
            return e;
        }
        if (e instanceof HttpClientErrorException h) {
            String detail = h.getResponseBodyAsString();
            if (h.getStatusCode() == HttpStatus.CONFLICT) {
                return new ConflictException("Ledger conflict: " + detail);
            }
            return new ValidationException("Ledger rejected the request (" + h.getStatusCode().value() + "): " + detail);
        }
        if (e instanceof RestClientException) {
            return new ServiceUnavailableException(
                    "Ledger is unavailable or the outcome is unknown; retry with the same idempotency key: " + e.getMessage());
        }
        return e;
    }
}

package com.securepay.payment.reconciliation;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Optional;

/** Read-only view of the ledger for the audit. "Not found" and "could not ask" are different answers. */
@Component
public class LedgerReader {

    public record JournalSummary(Long id, String reference, BigDecimal debits, BigDecimal credits) {
    }

    /** The ledger could not be asked (timeout, 5xx, auth): the payment is UNVERIFIED, never "missing". */
    public static class LedgerUnavailableException extends RuntimeException {
        public LedgerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    record Line(String direction, BigDecimal amount) {
    }

    record JournalDto(Long id, String reference, List<Line> lines) {
    }

    private final RestTemplate rest;
    private final String ledgerUrl;
    private final String user;
    private final String password;
    private final String secret;

    public LedgerReader(RestTemplate rest, Environment env) {
        this.rest = rest;
        this.ledgerUrl = env.getProperty("LEDGER_URL", "http://ledger-service:8080");
        this.user = env.getRequiredProperty("LEDGER_USER");
        this.password = env.getRequiredProperty("LEDGER_PASSWORD");
        this.secret = env.getRequiredProperty("INTERNAL_SECRET");
    }

    public Optional<JournalSummary> byReference(String reference) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Secret", secret);
        headers.setBasicAuth(user, password);
        try {
            ResponseEntity<JournalDto> reply = rest.exchange(URI.create(ledgerUrl + "/ledger/journals/by-reference/" + reference),
                    HttpMethod.GET, new HttpEntity<>(headers), JournalDto.class);
            JournalDto j = reply == null ? null : reply.getBody();
            if (j == null || j.id() == null) {
                throw new LedgerUnavailableException("Empty ledger reply for " + reference, null);
            }
            BigDecimal debits = BigDecimal.ZERO;
            BigDecimal credits = BigDecimal.ZERO;
            for (Line l : j.lines() == null ? List.<Line>of() : j.lines()) {
                if ("DEBIT".equals(l.direction())) debits = debits.add(l.amount());
                else if ("CREDIT".equals(l.direction())) credits = credits.add(l.amount());
            }
            return Optional.of(new JournalSummary(j.id(), j.reference(), debits, credits));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (LedgerUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new LedgerUnavailableException("Ledger lookup failed for " + reference + ": " + e.getMessage(), e);
        }
    }
}

package com.securepay.user.service;

import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.model.UserPaymentRequest;
import com.securepay.user.model.UserPaymentResponse;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;

/**
 * Client for payment-service. The caller's own JWT is forwarded, so payment-service independently enforces
 * permission and ownership (defense in depth); there is no shared service credential for this hop.
 */
@Component
public class PaymentClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public PaymentClient(RestTemplate restTemplate, Environment env) {
        this.restTemplate = restTemplate;
        this.baseUrl = env.getProperty("PAYMENT_URL", "http://payment-service:8080");
    }

    public UserPaymentResponse initiate(UserPaymentRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        forwardBearerToken(headers);
        try {
            return restTemplate.postForObject(URI.create(baseUrl + "/payments"),
                    new HttpEntity<>(request, headers), UserPaymentResponse.class);
        } catch (org.springframework.web.client.HttpStatusCodeException e) {
            // A definite refusal (limits, disabled, unknown party...) is explained; anything else is an unknown outcome.
            throw refusalOrUnknown(e);
        } catch (RestClientException e) {
            throw unknownOutcome(e);
        }
    }

    private static final java.util.Set<String> DEFINITE_503 = java.util.Set.of("PAYMENTS_DISABLED", "POLICY_UNAVAILABLE");

    static RuntimeException refusalOrUnknown(org.springframework.web.client.HttpStatusCodeException e) {
        String code = null;
        String message = null;
        try {
            var body = new com.fasterxml.jackson.databind.ObjectMapper().readTree(e.getResponseBodyAsString());
            code = body.path("errorCode").asText(null);
            message = body.path("message").asText(null);
        } catch (Exception notJson) {
            // fall through: no structured reason
        }
        int status = e.getStatusCode().value();
        boolean definite = (status >= 400 && status < 500 && status != 408) || (status == 503 && code != null && DEFINITE_503.contains(code));
        if (definite) {
            return new com.securepay.user.exception.PaymentRefusedException(HttpStatus.valueOf(status),
                    code == null ? "PAYMENT_REFUSED" : code,
                    message == null || message.isBlank() ? "The payment was not accepted. Nothing was taken from your account." : message);
        }
        return unknownOutcome(e);
    }

    private static ServiceUnavailableException unknownOutcome(RestClientException e) {
        return new ServiceUnavailableException(
                "Payment service did not return a result; the payment may still complete. "
                        + "Retry with the same correlationId. (" + e.getMessage() + ")");
    }

    public String history(Long userId) {
        HttpHeaders headers = new HttpHeaders();
        forwardBearerToken(headers);
        try {
            return restTemplate.exchange(URI.create(baseUrl + "/payments/history/" + userId), HttpMethod.GET,
                    new HttpEntity<>(headers), String.class).getBody();
        } catch (RestClientException e) {
            throw new ServiceUnavailableException("Payment service unavailable: " + e.getMessage());
        }
    }

    private static void forwardBearerToken(HttpHeaders headers) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt)) {
            throw new IllegalStateException("No bearer token to forward to payment-service");
        }
        headers.setBearerAuth(jwt.getToken().getTokenValue());
    }
}

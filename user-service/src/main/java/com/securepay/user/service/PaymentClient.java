package com.securepay.user.service;

import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.model.UserPaymentRequest;
import com.securepay.user.model.UserPaymentResponse;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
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
        } catch (RestClientException e) {
            throw new ServiceUnavailableException(
                    "Payment service did not return a result; the payment may still complete. "
                            + "Retry with the same correlationId. (" + e.getMessage() + ")");
        }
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

package com.securepay.user.service;

import com.securepay.user.exception.PaymentRefusedException;
import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.model.UserPaymentRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A definite refusal is explained to the customer; an unknown outcome is never presented as a failure. */
class PaymentClientTest {
    private RestTemplate rest;
    private PaymentClient client;

    @BeforeEach
    void setUp() {
        rest = mock(RestTemplate.class);
        client = new PaymentClient(rest, new MockEnvironment());
        Jwt jwt = new Jwt("tok", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"), Map.of("sub", "1"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static byte[] body(String code, String message) {
        return ("{\"errorCode\":\"" + code + "\",\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void limitRefusalIsPassedThroughWithItsReasonNotTurnedIntoAnUnknownOutcome() {
        when(rest.postForObject(any(java.net.URI.class), any(), any(Class.class))).thenThrow(HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", new HttpHeaders(), body("AMOUNT_ABOVE_MAXIMUM", "Amount exceeds the maximum of 100000.00"), StandardCharsets.UTF_8));

        assertThatThrownBy(() -> client.initiate(new UserPaymentRequest()))
                .isInstanceOfSatisfying(PaymentRefusedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getErrorCode()).isEqualTo("AMOUNT_ABOVE_MAXIMUM");
                    assertThat(e.getMessage()).contains("100000.00");
                });
    }

    @Test
    void paymentsSwitchedOffIsADefiniteRefusal() {
        when(rest.postForObject(any(java.net.URI.class), any(), any(Class.class))).thenThrow(HttpServerErrorException.create(
                HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable", new HttpHeaders(), body("PAYMENTS_DISABLED", "New payments are temporarily disabled"), StandardCharsets.UTF_8));

        assertThatThrownBy(() -> client.initiate(new UserPaymentRequest()))
                .isInstanceOfSatisfying(PaymentRefusedException.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENTS_DISABLED"));
    }

    @Test
    void serverErrorsAndTimeoutsRemainUnknownOutcomes() {
        when(rest.postForObject(any(java.net.URI.class), any(), any(Class.class))).thenThrow(HttpServerErrorException.create(
                HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", new HttpHeaders(), body("INTERNAL_SERVER_ERROR", "boom"), StandardCharsets.UTF_8));
        assertThatThrownBy(() -> client.initiate(new UserPaymentRequest())).isInstanceOf(ServiceUnavailableException.class).hasMessageContaining("may still complete");

        when(rest.postForObject(any(java.net.URI.class), any(), any(Class.class))).thenThrow(new ResourceAccessException("timed out"));
        assertThatThrownBy(() -> client.initiate(new UserPaymentRequest())).isInstanceOf(ServiceUnavailableException.class).hasMessageContaining("may still complete");
    }

    @Test
    void anUnstructuredRefusalStillGetsAnHonestMessage() {
        when(rest.postForObject(any(java.net.URI.class), any(), any(Class.class))).thenThrow(HttpClientErrorException.create(
                HttpStatus.FORBIDDEN, "Forbidden", new HttpHeaders(), "<html>no</html>".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        assertThatThrownBy(() -> client.initiate(new UserPaymentRequest()))
                .isInstanceOfSatisfying(PaymentRefusedException.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REFUSED"));
    }
}

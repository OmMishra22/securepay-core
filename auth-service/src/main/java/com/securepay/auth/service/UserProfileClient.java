package com.securepay.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Map;

/** Creates the banking profile in user-service; its id becomes the token's customer id (claim "cid"). */
@Component
public class UserProfileClient {
    private static final Logger log = LoggerFactory.getLogger(UserProfileClient.class);
    private final RestTemplate rest;
    private final String baseUrl;
    private final String secret;

    public UserProfileClient(RestTemplate rest,
                             @Value("${USER_SERVICE_URL:http://user-service:8080}") String baseUrl,
                             @Value("${INTERNAL_SECRET}") String secret) {
        this.rest = rest;
        this.baseUrl = baseUrl;
        this.secret = secret;
    }

    public record Profile(Long id) {
    }

    public Long createProfile(String name, String email, String phone) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Secret", secret);
        Map<String, Object> body = Map.of("name", name, "email", email, "phone", phone);
        try {
            Profile p = rest.postForObject(URI.create(baseUrl + "/internal/profiles"), new HttpEntity<>(body, headers), Profile.class);
            if (p == null || p.id() == null) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROFILE_SERVICE_UNAVAILABLE", "Profile service returned no id");
            }
            return p.id();
        } catch (HttpClientErrorException e) {
            log.warn("user-service refused the profile request: HTTP {}", e.getStatusCode().value());
            if (e.getStatusCode() == HttpStatus.CONFLICT) {
                throw ApiException.conflict("ALREADY_EXISTS", "Username or email is already registered");
            }
            throw ApiException.badRequest("PROFILE_REJECTED", "Profile data was rejected");
        } catch (RestClientException e) {
            // Never include the request body (name, e-mail, phone); the exception type and message are enough to diagnose.
            log.error("user-service profile call failed: {}: {}", e.getClass().getSimpleName(), e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROFILE_SERVICE_UNAVAILABLE",
                    "Customer profile service is unavailable; please retry");
        }
    }
}

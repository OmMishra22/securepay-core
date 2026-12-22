package com.securepay.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Checks a Google ID token: Google's signature (keys fetched from Google), not expired, issued by Google, issued for
 * THIS application's client id, and the email address is verified by Google. Nothing sent by the browser is trusted
 * except the token itself.
 */
@Component
public class GoogleIdentityVerifier {
    static final String JWKS_URI = "https://www.googleapis.com/oauth2/v3/certs";
    private static final List<String> ISSUERS = List.of("https://accounts.google.com", "accounts.google.com");

    public record Identity(String subject, String email, String name) {
    }

    private final String clientId;
    private final JwtDecoder decoder;

    @org.springframework.beans.factory.annotation.Autowired
    public GoogleIdentityVerifier(@Value("${auth.google.client-id:}") String clientId) {
        this(clientId, clientId == null || clientId.isBlank() ? null : NimbusJwtDecoder.withJwkSetUri(JWKS_URI).build());
    }

    GoogleIdentityVerifier(String clientId, JwtDecoder decoder) {
        this.clientId = clientId == null ? "" : clientId.trim();
        this.decoder = decoder;
    }

    public boolean enabled() {
        return !clientId.isEmpty() && decoder != null;
    }

    public String clientId() {
        return clientId;
    }

    public Identity verify(String idToken) {
        if (!enabled()) {
            throw ApiException.badRequest("GOOGLE_DISABLED", "Google sign-in is not enabled");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken);
        } catch (RuntimeException e) {
            throw invalid();
        }
        String issuer = jwt.getClaimAsString("iss");
        List<String> audience = jwt.getAudience();
        String subject = jwt.getSubject();
        String email = jwt.getClaimAsString("email");
        if (issuer == null || !ISSUERS.contains(issuer) || audience == null || !audience.contains(clientId)
                || subject == null || subject.isBlank() || subject.length() > 40 || email == null || email.isBlank()) {
            throw invalid();
        }
        Object verified = jwt.getClaim("email_verified");
        if (!(Boolean.TRUE.equals(verified) || "true".equals(verified))) {
            throw ApiException.unauthorized("GOOGLE_EMAIL_UNVERIFIED", "Google has not verified this email address");
        }
        return new Identity(subject, email.trim().toLowerCase(), jwt.getClaimAsString("name"));
    }

    private static ApiException invalid() {
        return ApiException.unauthorized("INVALID_GOOGLE_TOKEN", "The Google sign-in could not be verified");
    }
}

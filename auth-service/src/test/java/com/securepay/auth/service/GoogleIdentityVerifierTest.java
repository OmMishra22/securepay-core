package com.securepay.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.util.Date;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Uses a locally generated key pair in place of Google's, so the real verification logic runs without the network. */
class GoogleIdentityVerifierTest {
    private static final String CLIENT = "my-client.apps.googleusercontent.com";
    private RSAKey key;
    private GoogleIdentityVerifier verifier;

    @BeforeEach
    void setUp() throws Exception {
        key = new RSAKeyGenerator(2048).generate();
        verifier = new GoogleIdentityVerifier(CLIENT, NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build());
    }

    private String token(RSAKey signer, String iss, String aud, Object verified, long expiresInSeconds) throws Exception {
        JWTClaimsSet.Builder c = new JWTClaimsSet.Builder().issuer(iss).subject("1234567890").audience(aud)
                .claim("email", "Asha@Example.com").claim("name", "Asha Rao")
                .issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + expiresInSeconds * 1000));
        if (verified != null) {
            c.claim("email_verified", verified);
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), c.build());
        jwt.sign(new RSASSASigner(signer));
        return jwt.serialize();
    }

    @Test
    void acceptsAValidToken() throws Exception {
        var id = verifier.verify(token(key, "https://accounts.google.com", CLIENT, true, 300));
        assertEquals("1234567890", id.subject());
        assertEquals("asha@example.com", id.email());
        assertEquals("Asha Rao", id.name());
    }

    @Test
    void rejectsAnotherApplicationsToken() throws Exception {
        ApiException e = assertThrows(ApiException.class, () -> verifier.verify(token(key, "https://accounts.google.com", "someone-else", true, 300)));
        assertEquals("INVALID_GOOGLE_TOKEN", e.code());
    }

    @Test
    void rejectsAWrongIssuer() throws Exception {
        assertThrows(ApiException.class, () -> verifier.verify(token(key, "https://evil.example", CLIENT, true, 300)));
    }

    @Test
    void rejectsAnExpiredToken() throws Exception {
        assertThrows(ApiException.class, () -> verifier.verify(token(key, "https://accounts.google.com", CLIENT, true, -3600)));
    }

    @Test
    void rejectsATokenSignedWithAnotherKey() throws Exception {
        RSAKey other = new RSAKeyGenerator(2048).generate();
        assertThrows(ApiException.class, () -> verifier.verify(token(other, "https://accounts.google.com", CLIENT, true, 300)));
    }

    @Test
    void rejectsAnUnverifiedEmail() throws Exception {
        ApiException missing = assertThrows(ApiException.class, () -> verifier.verify(token(key, "https://accounts.google.com", CLIENT, null, 300)));
        assertEquals("GOOGLE_EMAIL_UNVERIFIED", missing.code());
        ApiException no = assertThrows(ApiException.class, () -> verifier.verify(token(key, "https://accounts.google.com", CLIENT, false, 300)));
        assertEquals("GOOGLE_EMAIL_UNVERIFIED", no.code());
    }

    @Test
    void garbageIsRejectedAndNoClientIdMeansDisabled() {
        assertThrows(ApiException.class, () -> verifier.verify("not-a-jwt"));
        GoogleIdentityVerifier off = new GoogleIdentityVerifier("");
        assertFalse(off.enabled());
        assertEquals("GOOGLE_DISABLED", assertThrows(ApiException.class, () -> off.verify("x")).code());
    }
}

package com.securepay.auth.service;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.securepay.auth.config.AuthProperties;
import com.securepay.auth.config.JwtKeys;
import com.securepay.auth.domain.AuthUser;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class TokenService {
    private final JwtEncoder encoder;
    private final JwtKeys keys;
    private final AuthProperties props;
    private final SecureRandom random = new SecureRandom();

    public TokenService(JwtKeys keys, AuthProperties props) {
        this.keys = keys;
        this.props = props;
        this.encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(keys.rsaKey())));
    }

    /**
     * Access token (RS256). While a password change is pending the token carries NO roles or permissions, so
     * every protected endpoint in every service refuses it; only /auth/change-password and /auth/me work.
     */
    public String issueAccessToken(AuthUser user) {
        Instant now = Instant.now();
        boolean restricted = user.isMustChangePassword();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(String.valueOf(user.getId()))
                .issuedAt(now)
                .expiresAt(now.plus(props.accessTokenTtl()))
                .id(UUID.randomUUID().toString())
                .claim("username", user.getUsername())
                .claim("roles", restricted ? List.of() : user.roleNames().stream().sorted().toList())
                .claim("permissions", restricted ? List.of() : user.permissions().stream().sorted().toList())
                .claim("pwd_change_required", restricted);
        if (user.getCustomerId() != null) {
            claims.claim("cid", user.getCustomerId());
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.rsaKey().getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    public long accessTtlSeconds() {
        return props.accessTokenTtl().toSeconds();
    }

    /** 256-bit opaque refresh token. Only its SHA-256 is persisted. */
    public String newRefreshToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

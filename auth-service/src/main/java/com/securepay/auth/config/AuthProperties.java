package com.securepay.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** All tunables come from configuration (auth.*), never hardcoded. */
@ConfigurationProperties(prefix = "auth")
public record AuthProperties(String issuer, Duration accessTokenTtl, Duration refreshTokenTtl,
                             int maxFailedAttempts, Duration lockDuration, Keys keys, Bootstrap bootstrap) {

    public AuthProperties {
        issuer = issuer == null ? "securepay-auth" : issuer;
        accessTokenTtl = accessTokenTtl == null ? Duration.ofMinutes(10) : accessTokenTtl;
        refreshTokenTtl = refreshTokenTtl == null ? Duration.ofDays(7) : refreshTokenTtl;
        maxFailedAttempts = maxFailedAttempts <= 0 ? 5 : maxFailedAttempts;
        lockDuration = lockDuration == null ? Duration.ofMinutes(15) : lockDuration;
        keys = keys == null ? new Keys(null, null) : keys;
        bootstrap = bootstrap == null ? new Bootstrap(null, null, null) : bootstrap;
    }

    /** PEM (PKCS#8 private / X.509 public). Both empty = ephemeral dev key pair (tokens die on restart). */
    public record Keys(String privateKeyPem, String publicKeyPem) {
    }

    /** Initial administrator, created only when configured and no ADMIN exists. No default credentials. */
    public record Bootstrap(String adminUsername, String adminPassword, String adminEmail) {
    }
}

package com.securepay.auth.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long userId;
    @Column(length = 64, nullable = false, unique = true)
    private String tokenHash;
    @Column(length = 36, nullable = false)
    private String familyId;
    private Instant expiresAt;
    private Instant revokedAt;
    private Instant createdAt = Instant.now();

    protected RefreshToken() {
    }

    public RefreshToken(Long userId, String tokenHash, String familyId, Instant expiresAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getTokenHash() { return tokenHash; }
    public String getFamilyId() { return familyId; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public void setRevokedAt(Instant t) { this.revokedAt = t; }
}

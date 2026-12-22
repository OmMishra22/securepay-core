package com.securepay.auth.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

@Entity
@Table(name = "auth_users")
public class AuthUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 60)
    private String username;
    @Column(nullable = false, unique = true, length = 160)
    private String email;
    @Column(nullable = false, length = 100)
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status = UserStatus.ACTIVE;
    private int failedAttempts;
    private Instant lockedUntil;
    private boolean mustChangePassword;
    private Long customerId;
    private Instant emailVerifiedAt;
    @Column(length = 40, unique = true)
    private String googleSub;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "auth_user_roles", joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    protected AuthUser() {
    }

    public AuthUser(String username, String email, String passwordHash, boolean mustChangePassword) {
        this.username = username;
        this.email = email;
        this.passwordHash = passwordHash;
        this.mustChangePassword = mustChangePassword;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public Set<String> roleNames() {
        return roles.stream().map(Role::getName).collect(Collectors.toSet());
    }

    public Set<String> permissions() {
        return roles.stream().flatMap(r -> r.getPermissions().stream()).collect(Collectors.toSet());
    }

    private void touch() { this.updatedAt = Instant.now(); }

    public String getGoogleSub() { return googleSub; }
    public void setGoogleSub(String sub) { this.googleSub = sub; touch(); }
    public Instant getEmailVerifiedAt() { return emailVerifiedAt; }
    public boolean isEmailVerified() { return emailVerifiedAt != null; }
    public void markEmailVerified(Instant at) { this.emailVerifiedAt = at; touch(); }
    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String h) { this.passwordHash = h; touch(); }
    public UserStatus getStatus() { return status; }
    public void setStatus(UserStatus s) { this.status = s; touch(); }
    public int getFailedAttempts() { return failedAttempts; }
    public void setFailedAttempts(int n) { this.failedAttempts = n; touch(); }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant t) { this.lockedUntil = t; touch(); }
    public boolean isMustChangePassword() { return mustChangePassword; }
    public void setMustChangePassword(boolean b) { this.mustChangePassword = b; touch(); }
    public Long getCustomerId() { return customerId; }
    public void setCustomerId(Long id) { this.customerId = id; touch(); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Set<Role> getRoles() { return roles; }
}

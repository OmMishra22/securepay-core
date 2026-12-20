package com.securepay.auth.service;

import com.securepay.auth.config.AuthProperties;
import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.RefreshToken;
import com.securepay.auth.domain.Role;
import com.securepay.auth.domain.UserStatus;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.RefreshTokenRepository;
import com.securepay.auth.repository.RoleRepository;
import com.securepay.auth.web.dto.TokenResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Login, refresh-token rotation, logout, self-registration and password change.
 * Deliberately NOT @Transactional at class level: a failed login must still persist its failed-attempt counter.
 */
@Service
public class AuthService {
    private static final String GENERIC = "Invalid credentials";

    private final AuthUserRepository users;
    private final RoleRepository roles;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final AuditService audit;
    private final AuthProperties props;
    private final UserProfileClient profiles;
    private final SecurityEvents events;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    private final String dummyHash;

    public AuthService(AuthUserRepository users, RoleRepository roles, RefreshTokenRepository refreshTokens,
                       PasswordEncoder encoder, TokenService tokens, AuditService audit, AuthProperties props,
                       UserProfileClient profiles, SecurityEvents events,
                       org.springframework.transaction.support.TransactionTemplate tx) {
        this.users = users;
        this.roles = roles;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.tokens = tokens;
        this.audit = audit;
        this.props = props;
        this.profiles = profiles;
        this.events = events;
        this.tx = tx;
        this.dummyHash = encoder.encode("dummy-password-for-timing-equalisation");
    }

    public TokenResponse login(String username, String password, String ip) {
        AuthUser user = users.findByUsernameIgnoreCase(username == null ? "" : username.trim()).orElse(null);
        Instant now = Instant.now();
        if (user == null) {
            encoder.matches(String.valueOf(password), dummyHash); // equalise timing: no username enumeration
            audit.record(username, "LOGIN", null, "FAILURE", "unknown user", ip);
            throw ApiException.unauthorized("INVALID_CREDENTIALS", GENERIC);
        }
        if (!user.isActive() || user.isLocked(now)) {
            audit.record(user.getUsername(), "LOGIN", user.getUsername(), "FAILURE",
                    user.isActive() ? "account locked" : "account disabled", ip);
            throw ApiException.unauthorized("INVALID_CREDENTIALS", GENERIC);
        }
        if (password == null || !encoder.matches(password, user.getPasswordHash())) {
            int failed = user.getFailedAttempts() + 1;
            if (failed >= props.maxFailedAttempts()) {
                user.setFailedAttempts(0);
                user.setLockedUntil(now.plus(props.lockDuration()));
                audit.record(user.getUsername(), "ACCOUNT_LOCKED", user.getUsername(), "SUCCESS",
                        "too many failed logins", ip);
            } else {
                user.setFailedAttempts(failed);
            }
            users.save(user);
            audit.record(user.getUsername(), "LOGIN", user.getUsername(), "FAILURE", "bad password", ip);
            throw ApiException.unauthorized("INVALID_CREDENTIALS", GENERIC);
        }
        if (user.getFailedAttempts() != 0 || user.getLockedUntil() != null) {
            user.setFailedAttempts(0);
            user.setLockedUntil(null);
            users.save(user);
        }
        audit.record(user.getUsername(), "LOGIN", user.getUsername(), "SUCCESS", null, ip);
        return issue(user, UUID.randomUUID().toString());
    }

    /** Single-use rotation. Presenting an already-used token revokes the whole chain (theft detection). */
    public TokenResponse refresh(String presented, String ip) {
        if (presented == null || presented.isBlank()) {
            throw ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Invalid refresh token");
        }
        Instant now = Instant.now();
        RefreshToken stored = refreshTokens.findByTokenHash(TokenService.hash(presented))
                .orElseThrow(() -> ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Invalid refresh token"));
        if (stored.getRevokedAt() != null) {
            refreshTokens.revokeFamily(stored.getFamilyId(), now);
            audit.record(null, "REFRESH_REUSE_DETECTED", "user:" + stored.getUserId(), "FAILURE",
                    "revoked token presented; session family revoked", ip);
            throw ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Invalid refresh token");
        }
        AuthUser user = users.findById(stored.getUserId()).orElse(null);
        if (stored.getExpiresAt().isBefore(now) || user == null || !user.isActive()) {
            refreshTokens.revokeFamily(stored.getFamilyId(), now);
            throw ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Invalid refresh token");
        }
        if (refreshTokens.revokeIfLive(stored.getId(), now) != 1) { // lost a race with a concurrent refresh
            refreshTokens.revokeFamily(stored.getFamilyId(), now);
            throw ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Invalid refresh token");
        }
        audit.record(user.getUsername(), "TOKEN_REFRESH", user.getUsername(), "SUCCESS", null, ip);
        return issue(user, stored.getFamilyId());
    }

    public void logout(String presented, String ip) {
        if (presented == null || presented.isBlank()) {
            return;
        }
        refreshTokens.findByTokenHash(TokenService.hash(presented)).ifPresent(t -> {
            refreshTokens.revokeFamily(t.getFamilyId(), Instant.now());
            audit.record(null, "LOGOUT", "user:" + t.getUserId(), "SUCCESS", null, ip);
        });
    }

    public AuthUser register(String username, String email, String password, String fullName, String phone, String ip) {
        String name = username.trim();
        PasswordPolicy.require(password, name);
        if (users.existsByUsernameIgnoreCase(name) || users.existsByEmailIgnoreCase(email.trim())) {
            throw ApiException.conflict("ALREADY_EXISTS", "Username or email is already registered");
        }
        Role customer = roles.findByName("CUSTOMER").orElseThrow(() -> new IllegalStateException("CUSTOMER role missing"));
        String normalizedEmail = email.trim().toLowerCase();
        // Profile first: if it fails nothing is stored here. (A crash between the two steps can leave an orphan
        // profile, never an auth user without one; the profile is harmless and cannot be claimed by email.)
        Long customerId = profiles.createProfile(fullName.trim(), normalizedEmail, phone.trim());
        AuthUser user = new AuthUser(name, normalizedEmail, encoder.encode(password), false);
        user.setCustomerId(customerId);
        user.getRoles().add(customer);
        try {
            user = users.save(user);
        } catch (DataIntegrityViolationException race) {
            throw ApiException.conflict("ALREADY_EXISTS", "Username or email is already registered");
        }
        audit.record(name, "REGISTER", name, "SUCCESS", null, ip);
        return user;
    }

    public void changePassword(Long userId, String oldPassword, String newPassword, String ip) {
        AuthUser user = users.findById(userId).orElseThrow(() -> ApiException.unauthorized("INVALID_CREDENTIALS", GENERIC));
        if (!encoder.matches(oldPassword, user.getPasswordHash())) {
            audit.record(user.getUsername(), "PASSWORD_CHANGE", user.getUsername(), "FAILURE", "bad current password", ip);
            throw ApiException.unauthorized("INVALID_CREDENTIALS", GENERIC);
        }
        PasswordPolicy.require(newPassword, user.getUsername());
        if (encoder.matches(newPassword, user.getPasswordHash())) {
            throw ApiException.badRequest("WEAK_PASSWORD", "New password must differ from the current one");
        }
        String newHash = encoder.encode(newPassword);
        // the change, the session revocation, its audit row and the security event commit together
        tx.executeWithoutResult(status -> {
            user.setPasswordHash(newHash);
            user.setMustChangePassword(false);
            users.save(user);
            refreshTokens.revokeAllForUser(user.getId(), Instant.now()); // force re-login everywhere
            events.record(SecurityEvents.PASSWORD_CHANGED, user);
            audit.record(user.getUsername(), "PASSWORD_CHANGE", user.getUsername(), "SUCCESS", null, ip);
        });
    }

    private TokenResponse issue(AuthUser user, String familyId) {
        String refresh = tokens.newRefreshToken();
        refreshTokens.save(new RefreshToken(user.getId(), TokenService.hash(refresh), familyId,
                Instant.now().plus(props.refreshTokenTtl())));
        return new TokenResponse(tokens.issueAccessToken(user), refresh, "Bearer", tokens.accessTtlSeconds(),
                user.isMustChangePassword(), user.getId(), user.getUsername(), user.roleNames());
    }
}

package com.securepay.auth.service;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.Role;
import com.securepay.auth.domain.UserStatus;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.RefreshTokenRepository;
import com.securepay.auth.repository.RoleRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Administrative user management. Every action is audited; privilege-escalation guards live here. */
@Service
public class UserAdminService {
    private static final String ADMIN = "ADMIN";

    private final AuthUserRepository users;
    private final RoleRepository roles;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final UserProfileClient profiles;
    private final SecurityEvents events;

    public UserAdminService(AuthUserRepository users, RoleRepository roles, RefreshTokenRepository refreshTokens,
                            PasswordEncoder encoder, AuditService audit, UserProfileClient profiles, SecurityEvents events) {
        this.users = users;
        this.roles = roles;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.audit = audit;
        this.profiles = profiles;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public Page<AuthUser> list(Pageable pageable) {
        return users.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public AuthUser get(Long id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User " + id + " not found"));
    }

    public List<Role> listRoles() {
        return roles.findAll();
    }

    @Transactional
    public AuthUser create(String username, String email, String temporaryPassword, Set<String> roleNames,
                           String fullName, String phone, String actor) {
        PasswordPolicy.require(temporaryPassword, username);
        if (users.existsByUsernameIgnoreCase(username.trim()) || users.existsByEmailIgnoreCase(email.trim())) {
            throw ApiException.conflict("ALREADY_EXISTS", "Username or email is already registered");
        }
        AuthUser user = new AuthUser(username.trim(), email.trim().toLowerCase(), encoder.encode(temporaryPassword), true);
        user.getRoles().addAll(resolve(roleNames == null || roleNames.isEmpty() ? Set.of("CUSTOMER") : roleNames));
        if (user.roleNames().contains("CUSTOMER")) { // customers need a banking profile (their token's "cid")
            if (fullName == null || fullName.isBlank() || phone == null || phone.isBlank()) {
                throw ApiException.badRequest("PROFILE_REQUIRED", "fullName and phone are required to create a CUSTOMER");
            }
            user.setCustomerId(profiles.createProfile(fullName.trim(), email.trim().toLowerCase(), phone.trim()));
        }
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("ALREADY_EXISTS", "Username or email is already registered");
        }
        audit.record(actor, "USER_CREATE", user.getUsername(), "SUCCESS", "roles=" + user.roleNames(), null);
        return user;
    }

    @Transactional
    public AuthUser deactivate(Long id, Long actorId, String actor) {
        AuthUser user = get(id);
        if (id.equals(actorId)) {
            throw ApiException.forbidden("SELF_DEACTIVATION", "You cannot deactivate your own account");
        }
        requireNotLastAdmin(user);
        user.setStatus(UserStatus.DISABLED);
        users.save(user);
        refreshTokens.revokeAllForUser(id, Instant.now()); // existing sessions cannot be refreshed
        events.record(SecurityEvents.ACCOUNT_DEACTIVATED, user);
        audit.record(actor, "USER_DEACTIVATE", user.getUsername(), "SUCCESS", null, null);
        return user;
    }

    @Transactional
    public AuthUser activate(Long id, String actor) {
        AuthUser user = get(id);
        user.setStatus(UserStatus.ACTIVE);
        users.save(user);
        events.record(SecurityEvents.ACCOUNT_ACTIVATED, user);
        audit.record(actor, "USER_ACTIVATE", user.getUsername(), "SUCCESS", null, null);
        return user;
    }

    @Transactional
    public AuthUser unlock(Long id, String actor) {
        AuthUser user = get(id);
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        users.save(user);
        audit.record(actor, "USER_UNLOCK", user.getUsername(), "SUCCESS", null, null);
        return user;
    }

    /** Admin sets a temporary password; the user must change it at next login and all sessions are revoked. */
    @Transactional
    public void resetPassword(Long id, String temporaryPassword, String actor) {
        AuthUser user = get(id);
        PasswordPolicy.require(temporaryPassword, user.getUsername());
        user.setPasswordHash(encoder.encode(temporaryPassword));
        user.setMustChangePassword(true);
        users.save(user);
        refreshTokens.revokeAllForUser(id, Instant.now());
        events.record(SecurityEvents.PASSWORD_RESET, user);
        audit.record(actor, "PASSWORD_RESET", user.getUsername(), "SUCCESS", null, null);
    }

    @Transactional
    public AuthUser setRoles(Long id, Set<String> roleNames, Long actorId, String actor) {
        AuthUser user = get(id);
        if (id.equals(actorId)) {
            throw ApiException.forbidden("SELF_ROLE_CHANGE", "You cannot change your own roles");
        }
        if (roleNames == null || roleNames.isEmpty()) {
            throw ApiException.badRequest("NO_ROLES", "At least one role is required");
        }
        Set<Role> target = resolve(roleNames);
        boolean losesAdmin = user.roleNames().contains(ADMIN) && target.stream().noneMatch(r -> ADMIN.equals(r.getName()));
        if (losesAdmin) {
            requireNotLastAdmin(user);
        }
        Set<String> before = user.roleNames();
        user.getRoles().clear();
        user.getRoles().addAll(target);
        users.save(user);
        refreshTokens.revokeAllForUser(id, Instant.now()); // permissions changed: force a fresh token
        audit.record(actor, "ROLES_CHANGE", user.getUsername(), "SUCCESS", before + " -> " + user.roleNames(), null);
        return user;
    }

    private Set<Role> resolve(Set<String> names) {
        Set<Role> result = new HashSet<>();
        for (String n : names) {
            result.add(roles.findByName(n.trim().toUpperCase()).orElseThrow(
                    () -> ApiException.badRequest("UNKNOWN_ROLE", "Unknown role: " + n)));
        }
        return result;
    }

    private void requireNotLastAdmin(AuthUser user) {
        if (user.isActive() && user.roleNames().contains(ADMIN) && users.countActiveWithRole(ADMIN) <= 1) {
            throw ApiException.conflict("LAST_ADMIN", "The last active administrator cannot be removed or deactivated");
        }
    }
}

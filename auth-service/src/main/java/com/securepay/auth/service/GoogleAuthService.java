package com.securepay.auth.service;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.Role;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.RoleRepository;
import com.securepay.auth.web.dto.TokenResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Sign in or sign up with Google. Accounts are found by Google's subject id, never by email. An existing password
 * account with the same email is NOT merged automatically: someone could have registered that address earlier without
 * proving they own it, and linking would hand them the real owner's Google login.
 */
@Service
public class GoogleAuthService {
    private static final Pattern PHONE = Pattern.compile("^[0-9\\-+\\s()]+$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GoogleIdentityVerifier verifier;
    private final AuthUserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder encoder;
    private final UserProfileClient profiles;
    private final AuditService audit;
    private final AuthService auth;

    public GoogleAuthService(GoogleIdentityVerifier verifier, AuthUserRepository users, RoleRepository roles,
                             PasswordEncoder encoder, UserProfileClient profiles, AuditService audit, AuthService auth) {
        this.verifier = verifier;
        this.users = users;
        this.roles = roles;
        this.encoder = encoder;
        this.profiles = profiles;
        this.audit = audit;
        this.auth = auth;
    }

    public TokenResponse signIn(String idToken, String phone, String ip) {
        GoogleIdentityVerifier.Identity who = verifier.verify(idToken);

        AuthUser existing = users.findByGoogleSub(who.subject()).orElse(null);
        if (existing != null) {
            if (!existing.isActive() || existing.isLocked(Instant.now())) {
                audit.record(existing.getUsername(), "LOGIN_GOOGLE", existing.getUsername(), "FAILURE", "account disabled or locked", ip);
                throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid credentials");
            }
            audit.record(existing.getUsername(), "LOGIN_GOOGLE", existing.getUsername(), "SUCCESS", null, ip);
            return auth.issue(existing, UUID.randomUUID().toString());
        }

        if (users.existsByEmailIgnoreCase(who.email())) {
            throw ApiException.conflict("EMAIL_ALREADY_REGISTERED",
                    "An account with this email already exists. Sign in with your username and password.");
        }
        if (phone == null || phone.isBlank()) {
            throw ApiException.badRequest("PHONE_REQUIRED", "Add a phone number to finish creating your account");
        }
        String cleanPhone = phone.trim();
        if (cleanPhone.length() > 30 || !PHONE.matcher(cleanPhone).matches()) {
            throw ApiException.badRequest("INVALID_PHONE", "Enter a valid phone number");
        }

        Role customer = roles.findByName("CUSTOMER").orElseThrow(() -> new IllegalStateException("CUSTOMER role missing"));
        String username = freeUsername(who.email());
        String fullName = who.name() == null || who.name().isBlank() ? username : who.name().trim();
        if (fullName.length() > 120) {
            fullName = fullName.substring(0, 120);
        }
        Long customerId = profiles.createProfile(fullName, who.email(), cleanPhone);
        // No usable password: a random secret nobody knows. Google is the only way in until a password is set by reset.
        AuthUser user = new AuthUser(username, who.email(), encoder.encode(randomSecret()), false);
        user.setCustomerId(customerId);
        user.getRoles().add(customer);
        user.setGoogleSub(who.subject());
        user.markEmailVerified(Instant.now());   // Google already verified the address
        try {
            user = users.save(user);
        } catch (DataIntegrityViolationException race) {
            throw ApiException.conflict("ALREADY_EXISTS", "This Google account or email is already registered");
        }
        audit.record(username, "REGISTER_GOOGLE", username, "SUCCESS", null, ip);
        return auth.issue(user, UUID.randomUUID().toString());
    }

    private String freeUsername(String email) {
        String base = email.substring(0, email.indexOf('@')).replaceAll("[^A-Za-z0-9._-]", "");
        if (base.length() < 3) {
            base = (base + "user").substring(0, Math.max(3, Math.min(8, base.length() + 4)));
        }
        if (base.length() > 50) {
            base = base.substring(0, 50);
        }
        String candidate = base;
        for (int i = 0; i < 20 && users.existsByUsernameIgnoreCase(candidate); i++) {
            candidate = base + (1000 + RANDOM.nextInt(9000));
        }
        return candidate;
    }

    private static String randomSecret() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}

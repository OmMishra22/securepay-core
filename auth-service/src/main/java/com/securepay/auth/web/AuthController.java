package com.securepay.auth.web;

import com.securepay.auth.config.JwtKeys;
import com.securepay.auth.service.AuthService;
import com.securepay.auth.web.dto.Requests;
import com.securepay.auth.web.dto.TokenResponse;
import com.securepay.auth.web.dto.UserView;
import com.securepay.auth.service.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
public class AuthController {
    private final AuthService auth;
    private final JwtKeys keys;
    private final RefreshCookie refreshCookie;
    private final com.securepay.auth.service.EmailVerificationService verification;
    private final com.securepay.auth.repository.AuthUserRepository userRepository;

    public AuthController(AuthService auth, JwtKeys keys, RefreshCookie refreshCookie,
                          com.securepay.auth.service.EmailVerificationService verification,
                          com.securepay.auth.repository.AuthUserRepository userRepository,
                          com.securepay.auth.service.GoogleAuthService google,
                          com.securepay.auth.service.GoogleIdentityVerifier googleVerifier) {
        this.google = google;
        this.googleVerifier = googleVerifier;
        this.auth = auth;
        this.keys = keys;
        this.refreshCookie = refreshCookie;
        this.verification = verification;
        this.userRepository = userRepository;
    }

    private final com.securepay.auth.service.GoogleAuthService google;
    private final com.securepay.auth.service.GoogleIdentityVerifier googleVerifier;

    /** Public: tells the sign-in page whether to show the Google button. The client id is not a secret. */
    @GetMapping("/auth/google/config")
    public Map<String, Object> googleConfig() {
        return Map.of("enabled", googleVerifier.enabled(), "clientId", googleVerifier.enabled() ? googleVerifier.clientId() : "");
    }

    @PostMapping("/auth/google")
    public TokenResponse googleSignIn(@Valid @RequestBody Requests.Google r, HttpServletRequest http, HttpServletResponse response) {
        TokenResponse t = google.signIn(r.idToken(), r.phone(), http.getRemoteAddr());
        refreshCookie.write(response, t.refreshToken());
        return t.withoutRefreshToken();
    }

    @PostMapping("/auth/login")
    public TokenResponse login(@Valid @RequestBody Requests.Login r, HttpServletRequest http, HttpServletResponse response) {
        TokenResponse t = auth.login(r.username(), r.password(), http.getRemoteAddr());
        refreshCookie.write(response, t.refreshToken());
        return t.withoutRefreshToken();
    }

    @PostMapping("/auth/refresh")
    public TokenResponse refresh(HttpServletRequest http, HttpServletResponse response) {
        requireCsrfHeader(http);
        try {
            TokenResponse t = auth.refresh(refreshCookie.read(http), http.getRemoteAddr());
            refreshCookie.write(response, t.refreshToken());
            return t.withoutRefreshToken();
        } catch (ApiException e) {
            refreshCookie.clear(response); // a rejected token must not linger in the browser
            throw e;
        }
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http, HttpServletResponse response) {
        requireCsrfHeader(http);
        auth.logout(refreshCookie.read(http), http.getRemoteAddr());
        refreshCookie.clear(response);
        return ResponseEntity.noContent().build();
    }

    private void requireCsrfHeader(HttpServletRequest http) {
        if (!refreshCookie.hasCsrfHeader(http)) {
            throw ApiException.forbidden("CSRF_HEADER_REQUIRED", "Missing required request header");
        }
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserView register(@Valid @RequestBody Requests.Register r, HttpServletRequest http) {
        var user = auth.register(r.username(), r.email(), r.password(), r.fullName(), r.phone(), http.getRemoteAddr());
        verification.sendBestEffort(user);
        return UserView.of(user);
    }

    /** Public: the link in the email is the credential. Always the same answer for any bad token. */
    @PostMapping("/auth/verify-email")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody Requests.VerifyEmail r, HttpServletRequest http) {
        verification.verify(r.token(), http.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    /**
     * Used by the gateway before every protected call: the token was already validated by the security filter; this
     * additionally confirms the account is still active, so deactivation takes effect within seconds.
     */
    @GetMapping("/auth/session-check")
    public ResponseEntity<Void> sessionCheck(@AuthenticationPrincipal Jwt jwt) {
        boolean active = userRepository.findById(Long.valueOf(jwt.getSubject()))
                .map(u -> u.getStatus() == com.securepay.auth.domain.UserStatus.ACTIVE).orElse(false);
        return active ? ResponseEntity.noContent().build() : ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    @PostMapping("/auth/resend-verification")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendVerification(@AuthenticationPrincipal Jwt jwt) {
        verification.resend(Long.valueOf(jwt.getSubject()));
    }

    @PostMapping("/auth/change-password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Requests.ChangePassword r,
                                               HttpServletRequest http) {
        auth.changePassword(Long.valueOf(jwt.getSubject()), r.currentPassword(), r.newPassword(), http.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/auth/me")
    public Map<String, Object> me(@AuthenticationPrincipal Jwt jwt) {
        boolean verified = userRepository.findById(Long.valueOf(jwt.getSubject())).map(com.securepay.auth.domain.AuthUser::isEmailVerified).orElse(false);
        return Map.of("emailVerified", verified, "userId", jwt.getSubject(), "username", jwt.getClaimAsString("username"),
                "roles", jwt.getClaimAsStringList("roles"), "permissions", jwt.getClaimAsStringList("permissions"),
                "passwordChangeRequired", Boolean.TRUE.equals(jwt.getClaim("pwd_change_required")));
    }

    @GetMapping(value = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public String jwks() {
        return keys.publicJwks();
    }
}

package com.securepay.auth.web;

import com.securepay.auth.config.JwtKeys;
import com.securepay.auth.service.AuthService;
import com.securepay.auth.web.dto.Requests;
import com.securepay.auth.web.dto.TokenResponse;
import com.securepay.auth.web.dto.UserView;
import jakarta.servlet.http.HttpServletRequest;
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

    public AuthController(AuthService auth, JwtKeys keys) {
        this.auth = auth;
        this.keys = keys;
    }

    @PostMapping("/auth/login")
    public TokenResponse login(@Valid @RequestBody Requests.Login r, HttpServletRequest http) {
        return auth.login(r.username(), r.password(), http.getRemoteAddr());
    }

    @PostMapping("/auth/refresh")
    public TokenResponse refresh(@Valid @RequestBody Requests.Refresh r, HttpServletRequest http) {
        return auth.refresh(r.refreshToken(), http.getRemoteAddr());
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(@RequestBody Requests.Refresh r, HttpServletRequest http) {
        auth.logout(r.refreshToken(), http.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserView register(@Valid @RequestBody Requests.Register r, HttpServletRequest http) {
        return UserView.of(auth.register(r.username(), r.email(), r.password(), r.fullName(), r.phone(), http.getRemoteAddr()));
    }

    @PostMapping("/auth/change-password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Requests.ChangePassword r,
                                               HttpServletRequest http) {
        auth.changePassword(Long.valueOf(jwt.getSubject()), r.currentPassword(), r.newPassword(), http.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/auth/me")
    public Map<String, Object> me(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("userId", jwt.getSubject(), "username", jwt.getClaimAsString("username"),
                "roles", jwt.getClaimAsStringList("roles"), "permissions", jwt.getClaimAsStringList("permissions"),
                "passwordChangeRequired", Boolean.TRUE.equals(jwt.getClaim("pwd_change_required")));
    }

    @GetMapping(value = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public String jwks() {
        return keys.publicJwks();
    }
}

package com.securepay.auth.web.dto;

import com.securepay.auth.domain.AuthUser;

import java.time.Instant;
import java.util.Set;

public record UserView(Long id, String username, String email, String status, Set<String> roles, boolean locked,
                       boolean mustChangePassword, Long customerId, Instant createdAt) {
    public static UserView of(AuthUser u) {
        return new UserView(u.getId(), u.getUsername(), u.getEmail(), u.getStatus().name(), u.roleNames(),
                u.isLocked(Instant.now()), u.isMustChangePassword(), u.getCustomerId(), u.getCreatedAt());
    }
}

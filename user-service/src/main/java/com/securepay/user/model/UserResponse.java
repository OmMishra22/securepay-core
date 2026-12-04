package com.securepay.user.model;

import java.math.BigDecimal;

/** Balance comes from the ledger; it is null when the ledger could not be read (never a fake 0). */
public record UserResponse(Long id, String name, String email, String phone, BigDecimal balance,
                           Long createdAt, Long updatedAt) {
    public static UserResponse of(User u, BigDecimal balance) {
        return new UserResponse(u.getId(), u.getName(), u.getEmail(), u.getPhone(), balance,
                u.getCreatedAt(), u.getUpdatedAt());
    }
}

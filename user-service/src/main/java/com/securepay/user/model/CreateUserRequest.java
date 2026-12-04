package com.securepay.user.model;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;

/** Explicit input contract: clients can no longer set id/timestamps through the entity (mass assignment). */
public record CreateUserRequest(
        @NotBlank(message = "Name is required") String name,
        @NotBlank(message = "Email is required") @Email(message = "Email must be valid") String email,
        @NotBlank(message = "Phone is required")
        @Pattern(regexp = "^[0-9\\-\\+\\s\\(\\)]+$", message = "Phone number format is invalid") String phone,
        @DecimalMin(value = "0.0", message = "Balance cannot be negative")
        @DecimalMax(value = "999999.99", message = "Initial balance cannot exceed 999999.99")
        @Digits(integer = 9, fraction = 4, message = "Initial balance has too many digits")
        BigDecimal balance) {
}

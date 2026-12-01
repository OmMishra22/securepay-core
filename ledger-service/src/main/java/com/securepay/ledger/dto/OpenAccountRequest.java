package com.securepay.ledger.dto;

import com.securepay.ledger.model.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record OpenAccountRequest(
        @NotBlank @Size(max = 64) String ownerRef,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull AccountType type) {
}

package com.securepay.ledger.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** Payload of the deprecated single-sided endpoints. Amount is parsed as BigDecimal, never double. */
public record LegacyEntryRequest(
        @NotNull Long transactionId,
        @NotNull @Min(0) Long userId,
        @NotNull @DecimalMin(value = "0.0001", message = "amount must be greater than 0") BigDecimal amount) {
}

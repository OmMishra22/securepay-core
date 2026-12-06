package com.securepay.user.model;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record FundingRequestBody(@NotNull @Positive Long customerId,
                                 @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
                                 @NotBlank @Size(max = 200) String reason) {
}

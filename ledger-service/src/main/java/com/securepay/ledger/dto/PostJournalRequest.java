package com.securepay.ledger.dto;

import com.securepay.ledger.posting.Direction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

public record PostJournalRequest(
        @NotBlank @Size(max = 100) String reference,
        @NotBlank @Pattern(regexp = "[A-Z_]{1,20}") String type,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @Size(max = 255) String description,
        @NotEmpty @Valid List<Line> lines) {

    public record Line(@NotNull Long accountId, @NotNull Direction direction, @NotNull BigDecimal amount) {
    }
}

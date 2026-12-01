package com.securepay.ledger.dto;

import jakarta.validation.constraints.Size;

public record ReverseJournalRequest(@Size(max = 255) String reason) {
}

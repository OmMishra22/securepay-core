package com.securepay.ledger.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** Shape of the deprecated history endpoint: signed amount (credit +, debit -). */
public record LegacyEntryView(Long id, Long journalId, String reference, Long userId,
                              BigDecimal amount, String entryType, Instant createdAt) {
}

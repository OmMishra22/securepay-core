package com.securepay.ledger.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** One posted ledger entry on an account, with the journal it belongs to. Newest first. */
public record StatementLine(Long entryId, Long journalId, String reference, String type, String description,
                            String direction, BigDecimal amount, Instant createdAt) {
}

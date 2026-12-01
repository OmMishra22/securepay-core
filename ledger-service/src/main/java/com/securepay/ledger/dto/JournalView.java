package com.securepay.ledger.dto;

import com.securepay.ledger.model.Journal;
import com.securepay.ledger.model.JournalEntry;
import com.securepay.ledger.posting.Direction;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record JournalView(Long id, String reference, String type, String currency, String description,
                          Long reversesJournalId, Instant createdAt, boolean replayed, List<Line> lines) {

    public record Line(Long accountId, Direction direction, BigDecimal amount) {
    }

    public static JournalView of(Journal j, List<JournalEntry> entries, boolean replayed) {
        return new JournalView(j.getId(), j.getReference(), j.getJournalType(), j.getCurrency(),
                j.getDescription(), j.getReversesJournalId(), j.getCreatedAt(), replayed,
                entries.stream().map(e -> new Line(e.getAccountId(), e.getDirection(), e.getAmount())).toList());
    }
}

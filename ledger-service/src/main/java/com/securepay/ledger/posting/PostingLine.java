package com.securepay.ledger.posting;

import java.math.BigDecimal;

/** One side of a journal posting. Pure value object, no framework dependencies. */
public record PostingLine(Long accountId, Direction direction, BigDecimal amount) {
}

package com.securepay.ledger.posting;

/** Side of a journal line. Account balance = sum(CREDIT) - sum(DEBIT). */
public enum Direction {
    DEBIT, CREDIT;

    public Direction opposite() {
        return this == DEBIT ? CREDIT : DEBIT;
    }
}

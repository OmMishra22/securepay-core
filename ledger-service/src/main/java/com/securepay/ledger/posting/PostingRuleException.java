package com.securepay.ledger.posting;

/** A posting violates a double-entry rule. Mapped to HTTP 400 by the service layer. */
public class PostingRuleException extends RuntimeException {
    public PostingRuleException(String message) {
        super(message);
    }
}

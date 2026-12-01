package com.securepay.ledger.posting;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.Currency;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure double-entry rules. No Spring, no I/O, no floating point: all comparisons use compareTo.
 */
public final class PostingRules {

    /** Matches DECIMAL(19,4) storage. */
    public static final int STORAGE_SCALE = 4;

    private PostingRules() {
    }

    /** Number of minor-unit digits allowed for the currency (e.g. INR=2, JPY=0). */
    public static int scaleFor(String currency) {
        if (currency == null || currency.length() != 3) {
            throw new PostingRuleException("currency must be a 3-letter ISO 4217 code");
        }
        final Currency c;
        try {
            c = Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw new PostingRuleException("unknown currency: " + currency);
        }
        int digits = c.getDefaultFractionDigits();
        if (digits < 0 || digits > STORAGE_SCALE) {
            throw new PostingRuleException("unsupported currency: " + currency);
        }
        return digits;
    }

    /**
     * Validates a posting: at least two lines, positive currency-precise amounts, non-null accounts,
     * and total debits equal total credits.
     */
    public static void validate(String currency, List<PostingLine> lines) {
        int scale = scaleFor(currency);
        if (lines == null || lines.size() < 2) {
            throw new PostingRuleException("a journal needs at least two lines");
        }
        BigDecimal debits = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        boolean hasDebit = false;
        boolean hasCredit = false;
        for (PostingLine line : lines) {
            if (line == null || line.accountId() == null || line.direction() == null || line.amount() == null) {
                throw new PostingRuleException("every line needs accountId, direction and amount");
            }
            BigDecimal amount = line.amount();
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new PostingRuleException("line amounts must be greater than zero");
            }
            if (amount.stripTrailingZeros().scale() > scale) {
                throw new PostingRuleException("amount " + amount.toPlainString()
                        + " has more than " + scale + " decimal places for " + currency);
            }
            if (line.direction() == Direction.DEBIT) {
                debits = debits.add(amount);
                hasDebit = true;
            } else {
                credits = credits.add(amount);
                hasCredit = true;
            }
        }
        if (!hasDebit || !hasCredit) {
            throw new PostingRuleException("a journal needs at least one debit and one credit");
        }
        if (debits.compareTo(credits) != 0) {
            throw new PostingRuleException("unbalanced journal: debits " + debits.toPlainString()
                    + " != credits " + credits.toPlainString());
        }
    }

    /** Net balance change per account (credit positive, debit negative). Keys ordered by account id. */
    public static Map<Long, BigDecimal> netEffects(List<PostingLine> lines) {
        Map<Long, BigDecimal> net = new java.util.TreeMap<>();
        for (PostingLine line : lines) {
            BigDecimal signed = line.direction() == Direction.CREDIT ? line.amount() : line.amount().negate();
            net.merge(line.accountId(), signed, BigDecimal::add);
        }
        return net;
    }

    /** The mirror posting used for reversals: every line with the opposite direction. */
    public static List<PostingLine> mirror(List<PostingLine> lines) {
        return lines.stream()
                .map(l -> new PostingLine(l.accountId(), l.direction().opposite(), l.amount()))
                .toList();
    }

    /**
     * Stable SHA-256 over reference, currency and the order-independent set of lines.
     * Amounts are normalised so 10, 10.0 and 10.00 hash identically.
     */
    public static String fingerprint(String reference, String currency, List<PostingLine> lines) {
        StringBuilder sb = new StringBuilder();
        sb.append(reference).append('|').append(currency);
        lines.stream()
                .sorted(Comparator.comparing(PostingLine::accountId)
                        .thenComparing(PostingLine::direction)
                        .thenComparing(l -> l.amount().stripTrailingZeros().toPlainString()))
                .forEach(l -> sb.append('|').append(l.accountId()).append(':').append(l.direction())
                        .append(':').append(l.amount().stripTrailingZeros().toPlainString()));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

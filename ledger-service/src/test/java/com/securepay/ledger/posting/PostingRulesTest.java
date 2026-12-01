package com.securepay.ledger.posting;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostingRulesTest {

    private static PostingLine d(long a, String amt) { return new PostingLine(a, Direction.DEBIT, new BigDecimal(amt)); }
    private static PostingLine c(long a, String amt) { return new PostingLine(a, Direction.CREDIT, new BigDecimal(amt)); }

    @Test
    void balancedJournalIsAccepted() {
        assertThatCode(() -> PostingRules.validate("INR", List.of(d(1, "10.10"), c(2, "10.10")))).doesNotThrowAnyException();
    }

    @Test
    void decimalSplitBalancesExactly() {
        assertThatCode(() -> PostingRules.validate("INR", List.of(d(1, "0.30"), c(2, "0.10"), c(3, "0.20")))).doesNotThrowAnyException();
    }

    @Test
    void unbalancedJournalIsRejected() {
        assertThatThrownBy(() -> PostingRules.validate("INR", List.of(d(1, "10.00"), c(2, "9.99"))))
                .isInstanceOf(PostingRuleException.class).hasMessageContaining("unbalanced");
    }

    @Test
    void structuralViolationsAreRejected() {
        assertThatThrownBy(() -> PostingRules.validate("INR", List.of(d(1, "10")))).isInstanceOf(PostingRuleException.class);
        assertThatThrownBy(() -> PostingRules.validate("INR", List.of(d(1, "5"), d(2, "5")))).isInstanceOf(PostingRuleException.class);
        assertThatThrownBy(() -> PostingRules.validate("INR", List.of(d(1, "0"), c(2, "0")))).isInstanceOf(PostingRuleException.class);
        assertThatThrownBy(() -> PostingRules.validate("INR", List.of(d(1, "-5"), c(2, "-5")))).isInstanceOf(PostingRuleException.class);
    }

    @Test
    void currencyPrecisionIsEnforced() {
        assertThatThrownBy(() -> PostingRules.validate("INR", List.of(d(1, "1.001"), c(2, "1.001")))).isInstanceOf(PostingRuleException.class);
        assertThatThrownBy(() -> PostingRules.validate("JPY", List.of(d(1, "1.5"), c(2, "1.5")))).isInstanceOf(PostingRuleException.class);
        assertThatCode(() -> PostingRules.validate("JPY", List.of(d(1, "150"), c(2, "150")))).doesNotThrowAnyException();
        assertThatCode(() -> PostingRules.validate("INR", List.of(d(1, "1.500"), c(2, "1.50")))).doesNotThrowAnyException();
    }

    @Test
    void unknownCurrencyIsRejected() {
        assertThatThrownBy(() -> PostingRules.validate("ZZZ", List.of(d(1, "1"), c(2, "1")))).isInstanceOf(PostingRuleException.class);
    }

    @Test
    void mirrorNetsToZeroAndStaysBalanced() {
        List<PostingLine> original = List.of(d(1, "10"), c(2, "10"));
        Map<Long, BigDecimal> a = PostingRules.netEffects(original);
        Map<Long, BigDecimal> b = PostingRules.netEffects(PostingRules.mirror(original));
        assertThat(a.get(1L).add(b.get(1L))).isEqualByComparingTo("0");
        assertThat(a.get(2L).add(b.get(2L))).isEqualByComparingTo("0");
        assertThatCode(() -> PostingRules.validate("INR", PostingRules.mirror(original))).doesNotThrowAnyException();
    }

    @Test
    void fingerprintIgnoresOrderAndScaleButNotContent() {
        String f1 = PostingRules.fingerprint("R1", "INR", List.of(d(1, "10"), c(2, "10")));
        assertThat(PostingRules.fingerprint("R1", "INR", List.of(c(2, "10.00"), d(1, "10.0")))).isEqualTo(f1);
        assertThat(PostingRules.fingerprint("R1", "INR", List.of(d(1, "10"), c(2, "11")))).isNotEqualTo(f1);
        assertThat(PostingRules.fingerprint("R2", "INR", List.of(d(1, "10"), c(2, "10")))).isNotEqualTo(f1);
    }
}

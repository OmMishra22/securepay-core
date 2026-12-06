package com.securepay.user.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PayeeViewTest {
    @Test
    void masksEverythingAfterTheFirstName() {
        assertThat(PayeeView.mask("Asha Menon")).isEqualTo("Asha M.");
        assertThat(PayeeView.mask("  Om   Prakash  Mishra ")).isEqualTo("Om P. M.");
    }

    @Test
    void singleNamesAndBlanksAreHandled() {
        assertThat(PayeeView.mask("Ommishra")).isEqualTo("Ommishra");
        assertThat(PayeeView.mask("   ")).isEqualTo("Customer");
        assertThat(PayeeView.mask(null)).isEqualTo("Customer");
    }

    @Test
    void initialsAreTakenByCodePointNotByChar() {
        assertThat(PayeeView.mask("Zoe \uD835\uDC00lpha")).isEqualTo("Zoe \uD835\uDC00.");
    }
}

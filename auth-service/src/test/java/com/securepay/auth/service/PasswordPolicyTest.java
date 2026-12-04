package com.securepay.auth.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {
    @Test
    void acceptsAStrongPassword() {
        assertThat(PasswordPolicy.violation("Tr0ub4dor-and-3-horses", "alice")).isNull();
    }

    @Test
    void rejectsShortMissingClassesUsernameAndCommon() {
        assertThat(PasswordPolicy.violation("Short1a", "alice")).contains("at least 12");
        assertThat(PasswordPolicy.violation("alllowercase123456", "alice")).contains("upper-case");
        assertThat(PasswordPolicy.violation("NOLOWERCASE123456", "alice")).contains("lower-case");
        assertThat(PasswordPolicy.violation("NoDigitsInHereAtAll", "alice")).contains("digit");
        assertThat(PasswordPolicy.violation("MyAlicePassw0rd!!", "alice")).contains("username");
        assertThat(PasswordPolicy.violation("Password1234", "bob")).contains("common");
        assertThat(PasswordPolicy.violation("A1" + "b".repeat(80), "bob")).contains("at most 72");
        assertThat(PasswordPolicy.violation(null, "bob")).isNotNull();
    }

    @Test
    void requireThrowsBadRequest() {
        assertThatThrownBy(() -> PasswordPolicy.require("weak", "x")).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo("WEAK_PASSWORD");
    }
}

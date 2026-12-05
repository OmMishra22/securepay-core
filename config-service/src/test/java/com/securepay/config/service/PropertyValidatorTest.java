package com.securepay.config.service;

import com.securepay.config.domain.ValueType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PropertyValidatorTest {
    private static final BigDecimal MIN = new BigDecimal("0.0001");
    private static final BigDecimal MAX = new BigDecimal("999999.9999");

    @Test
    void normalisesValidValues() {
        assertThat(PropertyValidator.normalize(ValueType.BOOLEAN, " TRUE ", null, null)).isEqualTo("true");
        assertThat(PropertyValidator.normalize(ValueType.INT, "5", BigDecimal.ONE, BigDecimal.TEN)).isEqualTo("5");
        assertThat(PropertyValidator.normalize(ValueType.DECIMAL, "100000", MIN, MAX)).isEqualTo("100000.00");
        assertThat(PropertyValidator.normalize(ValueType.DECIMAL, "1.2345", null, null)).isEqualTo("1.2345");
        assertThat(PropertyValidator.normalize(ValueType.DECIMAL, "1E3", null, null)).isEqualTo("1000.00");
        assertThat(PropertyValidator.normalize(ValueType.STRING, " hi ", null, null)).isEqualTo("hi");
    }

    @Test
    void rejectsInvalidValues() {
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.BOOLEAN, "yes", null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.INT, "1.5", null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.INT, "11", BigDecimal.ONE, BigDecimal.TEN)).hasMessageContaining("at most");
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.DECIMAL, "0", MIN, null)).hasMessageContaining("at least");
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.DECIMAL, "1.23456", null, null)).hasMessageContaining("decimal places");
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.DECIMAL, "1000000", MIN, MAX)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.STRING, "  ", null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PropertyValidator.normalize(ValueType.DECIMAL, "abc", null, null)).isInstanceOf(ApiException.class);
    }
}

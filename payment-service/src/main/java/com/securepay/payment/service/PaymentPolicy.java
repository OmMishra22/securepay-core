package com.securepay.payment.service;

import java.math.BigDecimal;

/** Parameter-driven payment rules, sourced from config-service (never hardcoded here). */
public record PaymentPolicy(boolean enabled, BigDecimal minAmount, BigDecimal maxAmount) {
}

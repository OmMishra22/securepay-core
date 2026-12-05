package com.securepay.payment.model;

import jakarta.validation.constraints.Size;

public record DecisionRequest(@Size(max = 200) String note) {
}

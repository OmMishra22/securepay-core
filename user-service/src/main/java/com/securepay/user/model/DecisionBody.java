package com.securepay.user.model;

import jakarta.validation.constraints.Size;

public record DecisionBody(@Size(max = 200) String note) {
}

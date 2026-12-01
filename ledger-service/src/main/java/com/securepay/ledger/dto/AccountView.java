package com.securepay.ledger.dto;

import com.securepay.ledger.model.Account;
import com.securepay.ledger.model.AccountType;

import java.math.BigDecimal;

public record AccountView(Long id, String ownerRef, String currency, AccountType type,
                          boolean allowNegative, boolean active, BigDecimal balance) {
    public static AccountView of(Account a) {
        return new AccountView(a.getId(), a.getOwnerRef(), a.getCurrency(), a.getAccountType(),
                a.isAllowNegative(), a.isActive(), a.getBalance());
    }
}

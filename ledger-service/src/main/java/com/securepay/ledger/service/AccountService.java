package com.securepay.ledger.service;

import com.securepay.ledger.dto.AccountView;
import com.securepay.ledger.exception.NotFoundException;
import com.securepay.ledger.model.Account;
import com.securepay.ledger.model.AccountType;
import com.securepay.ledger.posting.PostingRules;
import com.securepay.ledger.repository.AccountRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AccountService {

    private final AccountRepository accounts;
    private final TransactionTemplate tx;

    public AccountService(AccountRepository accounts, PlatformTransactionManager txManager) {
        this.accounts = accounts;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Idempotent: returns the existing account for (ownerRef, currency) or opens it. */
    public Account open(String ownerRef, String currency, AccountType type) {
        PostingRules.scaleFor(currency); // validates the currency code
        try {
            return tx.execute(s -> accounts.findByOwnerRefAndCurrency(ownerRef, currency)
                    .orElseGet(() -> accounts.save(new Account(ownerRef, currency, type, type == AccountType.SYSTEM))));
        } catch (DataIntegrityViolationException race) {
            return accounts.findByOwnerRefAndCurrency(ownerRef, currency).orElseThrow(() -> race);
        }
    }

    public AccountView get(Long id) {
        return accounts.findById(id).map(AccountView::of)
                .orElseThrow(() -> new NotFoundException("Account not found: " + id));
    }

    public Account findByOwner(String ownerRef, String currency) {
        return accounts.findByOwnerRefAndCurrency(ownerRef, currency)
                .orElseThrow(() -> new NotFoundException("Account not found for " + ownerRef + " " + currency));
    }
}

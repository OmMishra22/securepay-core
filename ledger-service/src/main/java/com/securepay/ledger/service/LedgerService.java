package com.securepay.ledger.service;

import com.securepay.ledger.dto.LegacyEntryRequest;
import com.securepay.ledger.dto.LegacyEntryView;
import com.securepay.ledger.exception.UnauthorizedException;
import com.securepay.ledger.exception.ValidationException;
import com.securepay.ledger.model.Account;
import com.securepay.ledger.model.AccountType;
import com.securepay.ledger.model.Journal;
import com.securepay.ledger.model.JournalEntry;
import com.securepay.ledger.posting.Direction;
import com.securepay.ledger.posting.PostingLine;
import com.securepay.ledger.repository.JournalEntryRepository;
import com.securepay.ledger.repository.JournalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Adapter that keeps the deprecated single-sided API (/ledger/debit|credit|reverse|history) working on top of
 * the double-entry engine. Every legacy call becomes a balanced journal against SYSTEM:CLEARING, so the
 * ledger always balances, debits now enforce sufficient funds, and money is exact. userId 0 maps to
 * SYSTEM:EXTERNAL. Callers should migrate to /ledger/journals (Phase 1.2).
 */
@Service
public class LedgerService {
    private static final Logger logger = LoggerFactory.getLogger(LedgerService.class);

    static final String SYSTEM_EXTERNAL = "SYSTEM:EXTERNAL";
    static final String SYSTEM_CLEARING = "SYSTEM:CLEARING";

    private final PostingService posting;
    private final AccountService accountService;
    private final JournalRepository journals;
    private final JournalEntryRepository entries;
    private final String internalSecret;
    private final String currency;

    public LedgerService(PostingService posting, AccountService accountService, JournalRepository journals,
                         JournalEntryRepository entries, Environment environment,
                         @Value("${ledger.default-currency:INR}") String currency) {
        this.posting = posting;
        this.accountService = accountService;
        this.journals = journals;
        this.entries = entries;
        this.internalSecret = environment.getProperty("INTERNAL_SECRET", "secret-key");
        this.currency = currency;
    }

    public void validateSecret(String secret) {
        boolean ok = secret != null && MessageDigest.isEqual(
                internalSecret.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            logger.warn("Invalid internal secret received");
            throw new UnauthorizedException("Invalid internal secret");
        }
    }

    public void debit(LegacyEntryRequest r) {
        post("DEBIT", r, Direction.DEBIT);
    }

    public void credit(LegacyEntryRequest r) {
        post("CREDIT", r, Direction.CREDIT);
    }

    /** Legacy "reverse" returns funds to the user (same effect as the old +amount REVERSE entry). */
    public void reverse(LegacyEntryRequest r) {
        post("REVERSE", r, Direction.CREDIT);
    }

    public List<LegacyEntryView> getHistory(Long userId) {
        if (userId == null || userId < 0) {
            throw new ValidationException("userId cannot be negative");
        }
        Account account = accountService.open(ownerRef(userId), currency,
                userId == 0 ? AccountType.SYSTEM : AccountType.CUSTOMER);
        List<JournalEntry> list = entries.findByAccountIdOrderByIdAsc(account.getId());
        Map<Long, Journal> byId = journals.findAllById(list.stream().map(JournalEntry::getJournalId).distinct().toList())
                .stream().collect(Collectors.toMap(Journal::getId, Function.identity()));
        return list.stream().map(e -> new LegacyEntryView(e.getId(), e.getJournalId(),
                byId.get(e.getJournalId()).getReference(), userId,
                e.getDirection() == Direction.CREDIT ? e.getAmount() : e.getAmount().negate(),
                e.getDirection().name(), e.getCreatedAt())).toList();
    }

    private void post(String kind, LegacyEntryRequest r, Direction userSide) {
        Account user = accountService.open(ownerRef(r.userId()), currency,
                r.userId() == 0 ? AccountType.SYSTEM : AccountType.CUSTOMER);
        Account clearing = accountService.open(SYSTEM_CLEARING, currency, AccountType.SYSTEM);
        BigDecimal amount = r.amount();
        List<PostingLine> lines = List.of(
                new PostingLine(user.getId(), userSide, amount),
                new PostingLine(clearing.getId(), userSide.opposite(), amount));
        posting.post(new PostingService.PostCommand(
                "LEGACY:" + kind + ":" + r.transactionId() + ":" + r.userId(),
                "LEGACY", currency, "Legacy " + kind + " txn " + r.transactionId(), lines, null));
    }

    private static String ownerRef(Long userId) {
        return userId == 0 ? SYSTEM_EXTERNAL : "USER:" + userId;
    }
}

package com.securepay.ledger.service;

import com.securepay.ledger.dto.JournalView;
import com.securepay.ledger.exception.ConflictException;
import com.securepay.ledger.exception.InsufficientFundsException;
import com.securepay.ledger.exception.NotFoundException;
import com.securepay.ledger.exception.ValidationException;
import com.securepay.ledger.model.Account;
import com.securepay.ledger.model.Journal;
import com.securepay.ledger.model.JournalEntry;
import com.securepay.ledger.posting.PostingLine;
import com.securepay.ledger.posting.PostingRuleException;
import com.securepay.ledger.posting.PostingRules;
import com.securepay.ledger.repository.AccountRepository;
import com.securepay.ledger.repository.JournalEntryRepository;
import com.securepay.ledger.repository.JournalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The only writer of financial truth. One call = one local ACID transaction that
 * (1) validates the journal balances, (2) locks every touched account in id order,
 * (3) checks currency, status and funds under the lock, (4) appends immutable entries and
 * (5) updates the balance projections. Posting is idempotent on {@code reference}.
 */
@Service
public class PostingService {
    private static final Logger log = LoggerFactory.getLogger(PostingService.class);

    public record PostCommand(String reference, String type, String currency, String description,
                              List<PostingLine> lines, Long reversesJournalId) {
    }

    private final AccountRepository accounts;
    private final JournalRepository journals;
    private final JournalEntryRepository entries;
    private final TransactionTemplate tx;

    public PostingService(AccountRepository accounts, JournalRepository journals,
                          JournalEntryRepository entries, PlatformTransactionManager txManager) {
        this.accounts = accounts;
        this.journals = journals;
        this.entries = entries;
        this.tx = new TransactionTemplate(txManager);
    }

    public JournalView post(PostCommand cmd) {
        try {
            return tx.execute(status -> doPost(cmd));
        } catch (DataIntegrityViolationException race) {
            // A concurrent request with the same reference committed first: treat as replay.
            JournalView replay = tx.execute(status -> journals.findByReference(cmd.reference())
                    .map(existing -> replay(existing, cmd)).orElse(null));
            if (replay == null) {
                throw race;
            }
            return replay;
        }
    }

    public JournalView reverse(Long journalId, String reason) {
        Journal original = journals.findById(journalId)
                .orElseThrow(() -> new NotFoundException("Journal not found: " + journalId));
        if (original.getReversesJournalId() != null) {
            throw new ConflictException("CANNOT_REVERSE_REVERSAL", "A reversal journal cannot be reversed");
        }
        List<PostingLine> mirrored = PostingRules.mirror(entries.findByJournalIdOrderByIdAsc(journalId).stream()
                .map(e -> new PostingLine(e.getAccountId(), e.getDirection(), e.getAmount())).toList());
        String description = "Reversal of " + original.getReference() + (reason == null ? "" : ": " + reason);
        return post(new PostCommand("REV:" + original.getReference(), "REVERSAL", original.getCurrency(),
                description.length() > 255 ? description.substring(0, 255) : description,
                mirrored, original.getId()));
    }

    public JournalView getJournal(Long id) {
        Journal j = journals.findById(id).orElseThrow(() -> new NotFoundException("Journal not found: " + id));
        return JournalView.of(j, entries.findByJournalIdOrderByIdAsc(id), false);
    }

    public JournalView getByReference(String reference) {
        Journal j = journals.findByReference(reference)
                .orElseThrow(() -> new NotFoundException("Journal not found: " + reference));
        return JournalView.of(j, entries.findByJournalIdOrderByIdAsc(j.getId()), false);
    }

    private JournalView doPost(PostCommand cmd) {
        try {
            PostingRules.validate(cmd.currency(), cmd.lines());
        } catch (PostingRuleException e) {
            throw new ValidationException(e.getMessage());
        }

        // Lock first, read second. Under REPEATABLE READ the snapshot is taken at the first plain read, so a
        // concurrent duplicate that waited on the row locks sees the winner's committed journal here and
        // replays it instead of failing a funds check against already-moved money.
        Set<Long> ids = new TreeSet<>();
        cmd.lines().forEach(l -> ids.add(l.accountId()));
        List<Account> locked = accounts.lockAllByIdOrdered(ids);
        if (locked.size() != ids.size()) {
            throw new NotFoundException("One or more accounts do not exist");
        }

        var existing = journals.findByReference(cmd.reference());
        if (existing.isPresent()) {
            return replay(existing.get(), cmd);
        }
        if (cmd.reversesJournalId() != null && journals.existsByReversesJournalId(cmd.reversesJournalId())) {
            throw new ConflictException("ALREADY_REVERSED", "Journal " + cmd.reversesJournalId() + " is already reversed");
        }

        Map<Long, BigDecimal> net = PostingRules.netEffects(cmd.lines());
        for (Account a : locked) {
            if (!a.isActive()) {
                throw new ValidationException("Account " + a.getId() + " is not active");
            }
            if (!a.getCurrency().equals(cmd.currency())) {
                throw new ValidationException("Account " + a.getId() + " currency " + a.getCurrency()
                        + " does not match journal currency " + cmd.currency());
            }
            BigDecimal after = a.getBalance().add(net.get(a.getId()));
            if (!a.isAllowNegative() && after.compareTo(BigDecimal.ZERO) < 0) {
                throw new InsufficientFundsException("Insufficient funds in account " + a.getId());
            }
        }

        Journal journal = journals.saveAndFlush(new Journal(cmd.reference(),
                PostingRules.fingerprint(cmd.reference(), cmd.currency(), cmd.lines()),
                cmd.type(), cmd.currency(), cmd.description(), cmd.reversesJournalId()));
        List<JournalEntry> saved = entries.saveAll(cmd.lines().stream()
                .map(l -> new JournalEntry(journal.getId(), l.accountId(), l.direction(), l.amount())).toList());
        locked.forEach(a -> a.applyDelta(net.get(a.getId())));
        accounts.saveAll(locked);

        log.info("Journal posted id={} ref={} type={} lines={}", journal.getId(), cmd.reference(), cmd.type(), saved.size());
        return JournalView.of(journal, saved, false);
    }

    /** Same reference + same payload = replay of the original result; different payload = conflict. */
    private JournalView replay(Journal existing, PostCommand cmd) {
        String fp = PostingRules.fingerprint(cmd.reference(), cmd.currency(), cmd.lines());
        if (!existing.getRequestFingerprint().equals(fp)) {
            throw new ConflictException("IDEMPOTENCY_PAYLOAD_MISMATCH",
                    "Reference " + cmd.reference() + " was already used with a different payload");
        }
        return JournalView.of(existing, entries.findByJournalIdOrderByIdAsc(existing.getId()), true);
    }
}

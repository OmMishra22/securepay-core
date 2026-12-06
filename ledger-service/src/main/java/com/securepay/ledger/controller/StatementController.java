package com.securepay.ledger.controller;

import com.securepay.ledger.dto.StatementLine;
import com.securepay.ledger.model.Journal;
import com.securepay.ledger.repository.JournalEntryRepository;
import com.securepay.ledger.repository.JournalRepository;
import com.securepay.ledger.service.AccountService;
import com.securepay.ledger.service.LedgerService;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Read-only account statement for the services that own customer-facing views. Internal-secret protected. */
@RestController
@RequestMapping("/ledger")
public class StatementController {
    private final AccountService accounts;
    private final JournalEntryRepository entries;
    private final JournalRepository journals;
    private final LedgerService auth;

    public StatementController(AccountService accounts, JournalEntryRepository entries, JournalRepository journals, LedgerService auth) {
        this.accounts = accounts;
        this.entries = entries;
        this.journals = journals;
        this.auth = auth;
    }

    @GetMapping("/accounts/{id}/statement")
    public List<StatementLine> statement(@PathVariable Long id, @RequestParam(defaultValue = "50") int size,
                                         @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        accounts.get(id); // 404 for an unknown account
        var page = entries.findByAccountIdOrderByIdDesc(id, PageRequest.of(0, Math.min(Math.max(size, 1), 200))).getContent();
        Map<Long, Journal> byId = journals.findAllById(page.stream().map(e -> e.getJournalId()).distinct().toList())
                .stream().collect(Collectors.toMap(Journal::getId, Function.identity()));
        return page.stream().map(e -> {
            Journal j = byId.get(e.getJournalId());
            return new StatementLine(e.getId(), e.getJournalId(), j.getReference(), j.getJournalType(), j.getDescription(),
                    e.getDirection().name(), e.getAmount(), e.getCreatedAt());
        }).toList();
    }
}

package com.securepay.ledger.controller;

import com.securepay.ledger.dto.*;
import com.securepay.ledger.model.Account;
import com.securepay.ledger.posting.PostingLine;
import com.securepay.ledger.service.AccountService;
import com.securepay.ledger.service.LedgerService;
import com.securepay.ledger.service.PostingService;
import com.securepay.ledger.service.PostingService.PostCommand;
import com.securepay.ledger.repository.JournalEntryRepository;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Double-entry API. Internal service-to-service only; protected by the same internal-secret mechanism. */
@RestController
@RequestMapping("/ledger")
public class JournalController {

    private final PostingService posting;
    private final AccountService accountService;
    private final JournalEntryRepository entries;
    private final LedgerService auth;

    public JournalController(PostingService posting, AccountService accountService,
                             JournalEntryRepository entries, LedgerService auth) {
        this.posting = posting;
        this.accountService = accountService;
        this.entries = entries;
        this.auth = auth;
    }

    @PostMapping("/accounts")
    public ResponseEntity<AccountView> openAccount(@Valid @RequestBody OpenAccountRequest request,
                                                   @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        Account a = accountService.open(request.ownerRef(), request.currency(), request.type());
        return ResponseEntity.status(HttpStatus.CREATED).body(AccountView.of(a));
    }

    @GetMapping("/accounts/{id}")
    public AccountView getAccount(@PathVariable Long id, @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        return accountService.get(id);
    }

    @GetMapping("/accounts/{id}/entries")
    public List<JournalView.Line> accountEntries(@PathVariable Long id,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "50") int size,
                                                 @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        accountService.get(id);
        return entries.findByAccountIdOrderByIdDesc(id, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)))
                .map(e -> new JournalView.Line(e.getAccountId(), e.getDirection(), e.getAmount())).getContent();
    }

    /** 201 when newly posted, 200 when the reference was already posted with an identical payload. */
    @PostMapping("/journals")
    public ResponseEntity<JournalView> post(@Valid @RequestBody PostJournalRequest request,
                                            @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        List<PostingLine> lines = request.lines().stream()
                .map(l -> new PostingLine(l.accountId(), l.direction(), l.amount())).toList();
        JournalView view = posting.post(new PostCommand(request.reference(), request.type(), request.currency(),
                request.description(), lines, null));
        return ResponseEntity.status(view.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(view);
    }

    @GetMapping("/journals/{id}")
    public JournalView getJournal(@PathVariable Long id, @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        return posting.getJournal(id);
    }

    @GetMapping("/journals/by-reference/{reference}")
    public JournalView getByReference(@PathVariable String reference, @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        return posting.getByReference(reference);
    }

    @PostMapping("/journals/{id}/reverse")
    public ResponseEntity<JournalView> reverse(@PathVariable Long id,
                                               @Valid @RequestBody(required = false) ReverseJournalRequest request,
                                               @RequestHeader("X-Internal-Secret") String secret) {
        auth.validateSecret(secret);
        JournalView view = posting.reverse(id, request == null ? null : request.reason());
        return ResponseEntity.status(view.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(view);
    }
}

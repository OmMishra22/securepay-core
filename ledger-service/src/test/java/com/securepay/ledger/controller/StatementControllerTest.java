package com.securepay.ledger.controller;

import com.securepay.ledger.dto.StatementLine;
import com.securepay.ledger.model.Journal;
import com.securepay.ledger.model.JournalEntry;
import com.securepay.ledger.posting.Direction;
import com.securepay.ledger.repository.JournalEntryRepository;
import com.securepay.ledger.repository.JournalRepository;
import com.securepay.ledger.service.AccountService;
import com.securepay.ledger.service.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StatementControllerTest {
    private final AccountService accounts = mock(AccountService.class);
    private final JournalEntryRepository entries = mock(JournalEntryRepository.class);
    private final JournalRepository journals = mock(JournalRepository.class);
    private final LedgerService auth = mock(LedgerService.class);
    private final StatementController controller = new StatementController(accounts, entries, journals, auth);

    @Test
    void joinsEntriesToTheirJournalsNewestFirstAndChecksTheSecret() {
        JournalEntry e = mock(JournalEntry.class);
        when(e.getId()).thenReturn(11L);
        when(e.getJournalId()).thenReturn(3L);
        when(e.getDirection()).thenReturn(Direction.CREDIT);
        when(e.getAmount()).thenReturn(new BigDecimal("250.00"));
        when(e.getCreatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        Journal j = mock(Journal.class);
        when(j.getId()).thenReturn(3L);
        when(j.getReference()).thenReturn("DEPOSIT:FUNDING-9");
        when(j.getJournalType()).thenReturn("DEPOSIT");
        when(j.getDescription()).thenReturn("Approved funding #9");
        when(entries.findByAccountIdOrderByIdDesc(eq(55L), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(e)));
        when(journals.findAllById(any())).thenReturn(List.of(j));

        List<StatementLine> lines = controller.statement(55L, 50, "s3cret");

        verify(auth).validateSecret("s3cret");
        assertEquals(1, lines.size());
        assertEquals("DEPOSIT:FUNDING-9", lines.get(0).reference());
        assertEquals("CREDIT", lines.get(0).direction());
        assertEquals(new BigDecimal("250.00"), lines.get(0).amount());
    }

    @Test
    void sizeIsCapped() {
        when(entries.findByAccountIdOrderByIdDesc(eq(1L), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of()));
        when(journals.findAllById(any())).thenReturn(List.of());
        controller.statement(1L, 100000, "s");
        verify(entries).findByAccountIdOrderByIdDesc(1L, PageRequest.of(0, 200));
    }
}

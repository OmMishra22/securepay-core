package com.securepay.ledger.repository;

import com.securepay.ledger.model.JournalEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {
    List<JournalEntry> findByJournalIdOrderByIdAsc(Long journalId);
    Page<JournalEntry> findByAccountIdOrderByIdDesc(Long accountId, Pageable pageable);
    List<JournalEntry> findByAccountIdOrderByIdAsc(Long accountId);

    /** Recomputed balance straight from entries, used for reconciliation against the projection. */
    @Query("select coalesce(sum(case when e.direction = com.securepay.ledger.posting.Direction.CREDIT "
            + "then e.amount else -e.amount end), 0) from JournalEntry e where e.accountId = :accountId")
    BigDecimal sumSigned(@Param("accountId") Long accountId);
}

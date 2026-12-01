package com.securepay.ledger.repository;

import com.securepay.ledger.model.Journal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface JournalRepository extends JpaRepository<Journal, Long> {
    Optional<Journal> findByReference(String reference);
    boolean existsByReversesJournalId(Long reversesJournalId);
}

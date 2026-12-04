package com.securepay.auth.repository;

import com.securepay.auth.domain.AuditEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditRepository extends JpaRepository<AuditEntry, Long> {
    Page<AuditEntry> findAllByOrderByIdDesc(Pageable pageable);
}

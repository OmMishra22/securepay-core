package com.securepay.auth.repository;

import com.securepay.auth.domain.AuditEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditRepository extends JpaRepository<AuditEntry, Long> {
    Page<AuditEntry> findAllByOrderByIdDesc(Pageable pageable);

    /** Optional exact-match filters; a null filter matches everything. Newest first. */
    @Query("select a from AuditEntry a where (:actor is null or a.actor = :actor) and (:action is null or a.action = :action) "
            + "and (:outcome is null or a.outcome = :outcome) order by a.id desc")
    Page<AuditEntry> search(@Param("actor") String actor, @Param("action") String action,
                            @Param("outcome") String outcome, Pageable pageable);
}

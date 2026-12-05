package com.securepay.config.repository;

import com.securepay.config.domain.ChangeRequest;
import com.securepay.config.domain.ChangeStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface ChangeRequestRepository extends JpaRepository<ChangeRequest, Long> {
    List<ChangeRequest> findByStatusOrderByIdDesc(ChangeStatus status, Pageable page);

    List<ChangeRequest> findAllByOrderByIdDesc(Pageable page);

    /** Atomic decision: only while PENDING, not expired, and the checker differs from the maker. Joins the caller's transaction. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ChangeRequest c set c.status = :newStatus, c.checkerId = :checkerId, c.checkerName = :checkerName, "
            + "c.decisionNote = :note, c.decidedAt = :now "
            + "where c.id = :id and c.status = com.securepay.config.domain.ChangeStatus.PENDING "
            + "and c.makerId <> :checkerId and c.expiresAt > :now")
    int decide(@Param("id") Long id, @Param("newStatus") ChangeStatus newStatus, @Param("checkerId") String checkerId,
               @Param("checkerName") String checkerName, @Param("note") String note, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ChangeRequest c set c.status = com.securepay.config.domain.ChangeStatus.EXPIRED, c.decidedAt = :now "
            + "where c.status = com.securepay.config.domain.ChangeStatus.PENDING and c.expiresAt <= :now")
    int expireOverdue(@Param("now") Instant now);
}

package com.securepay.payment.repository;

import com.securepay.payment.model.ApprovalRequest;
import com.securepay.payment.model.ApprovalStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, Long> {

    List<ApprovalRequest> findByStatusOrderByIdDesc(ApprovalStatus status, Pageable page);

    List<ApprovalRequest> findAllByOrderByIdDesc(Pageable page);

    /**
     * The one and only way a decision is recorded: succeeds (returns 1) only while the request is PENDING,
     * not expired, and the checker is a different person than the maker. Atomic, so two concurrent approvers
     * can never both win, and a maker can never approve their own request even if every upstream check is bypassed.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ApprovalRequest a set a.status = :newStatus, a.checkerId = :checkerId, a.checkerName = :checkerName, "
            + "a.decisionNote = :note, a.decidedAt = :now "
            + "where a.id = :id and a.status = com.securepay.payment.model.ApprovalStatus.PENDING "
            + "and a.makerId <> :checkerId and a.expiresAt > :now")
    int decide(@Param("id") Long id, @Param("newStatus") ApprovalStatus newStatus, @Param("checkerId") String checkerId,
               @Param("checkerName") String checkerName, @Param("note") String note, @Param("now") Instant now);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ApprovalRequest a set a.status = :status, a.decisionNote = :note, a.decidedAt = :now where a.id = :id")
    int markOutcome(@Param("id") Long id, @Param("status") ApprovalStatus status, @Param("note") String note, @Param("now") Instant now);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ApprovalRequest a set a.status = com.securepay.payment.model.ApprovalStatus.EXPIRED, a.decidedAt = :now "
            + "where a.status = com.securepay.payment.model.ApprovalStatus.PENDING and a.expiresAt <= :now")
    int expireOverdue(@Param("now") Instant now);
}

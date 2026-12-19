package com.securepay.user.repository;

import com.securepay.user.model.FundingRequest;
import com.securepay.user.model.FundingStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Repository
public interface FundingRequestRepository extends JpaRepository<FundingRequest, Long> {

    /** The decision is one conditional UPDATE: still pending, not expired and decided by someone other than the maker. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update FundingRequest f set f.status = :newStatus, f.checkerId = :checkerId, f.checkerName = :checkerName, "
            + "f.decisionNote = :note, f.decidedAt = :now "
            + "where f.id = :id and f.status = com.securepay.user.model.FundingStatus.PENDING "
            + "and f.makerId <> :checkerId and f.expiresAt > :now")
    int decide(@Param("id") Long id, @Param("newStatus") FundingStatus newStatus, @Param("checkerId") String checkerId,
               @Param("checkerName") String checkerName, @Param("note") String note, @Param("now") Instant now);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update FundingRequest f set f.status = com.securepay.user.model.FundingStatus.POSTED, f.postedAt = :now "
            + "where f.id = :id and f.status = com.securepay.user.model.FundingStatus.APPROVED")
    int markPosted(@Param("id") Long id, @Param("now") Instant now);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update FundingRequest f set f.status = com.securepay.user.model.FundingStatus.EXPIRED, f.decidedAt = :now "
            + "where f.status = com.securepay.user.model.FundingStatus.PENDING and f.expiresAt <= :now")
    int expireOverdue(@Param("now") Instant now);

    List<FundingRequest> findAllByOrderByIdDesc(Pageable page);

    List<FundingRequest> findByStatusOrderByIdDesc(FundingStatus status, Pageable page);

    long countByCustomerIdAndStatus(Long customerId, FundingStatus status);

    List<FundingRequest> findByCustomerIdOrderByIdDesc(Long customerId, Pageable page);
}

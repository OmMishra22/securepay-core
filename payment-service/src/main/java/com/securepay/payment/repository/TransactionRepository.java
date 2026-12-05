package com.securepay.payment.repository;

import com.securepay.payment.model.Transaction;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, Long> {
    Optional<Transaction> findByCorrelationId(String correlationId);

    List<Transaction> findByFromUserIdOrToUserId(Long fromUserId, Long toUserId);

    /**
     * Atomic lease claim: exactly one caller (request thread or recovery worker, in any instance) gets 1.
     * The lease expires on its own, so a crashed worker never blocks a payment forever.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Transaction t set t.leaseUntil = :leaseUntil "
            + "where t.id = :id and (t.leaseUntil is null or t.leaseUntil < :now)")
    int claim(@Param("id") Long id, @Param("now") Instant now, @Param("leaseUntil") Instant leaseUntil);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Transaction t set t.leaseUntil = null where t.id = :id")
    int release(@Param("id") Long id);

    /** Executable payments whose retry time has come and that nobody holds. Oldest first. */
    @Query("select t.id from Transaction t where t.state in :states "
            + "and ((t.nextAttemptAt is null and t.updatedAt < :cutoff) or t.nextAttemptAt <= :now) "
            + "and (t.leaseUntil is null or t.leaseUntil < :now) order by t.id")
    List<Long> findDueIds(@Param("states") List<com.securepay.payment.model.TransactionState> states,
                          @Param("now") Instant now, @Param("cutoff") Instant cutoff, Pageable page);

    /** Payments touched in [since, settledBefore]: the upper bound keeps in-flight saga steps out of the audit. */
    @Query("select t from Transaction t where t.updatedAt >= :since and t.updatedAt <= :settledBefore order by t.id")
    List<Transaction> findForReconciliation(@Param("since") Instant since, @Param("settledBefore") Instant settledBefore,
                                            Pageable page);
}

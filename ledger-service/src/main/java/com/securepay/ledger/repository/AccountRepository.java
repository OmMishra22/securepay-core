package com.securepay.ledger.repository;

import com.securepay.ledger.model.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AccountRepository extends JpaRepository<Account, Long> {

    Optional<Account> findByOwnerRefAndCurrency(String ownerRef, String currency);

    /** Locks rows with SELECT ... FOR UPDATE in ascending id order, preventing lock-order deadlocks. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id asc")
    List<Account> lockAllByIdOrdered(@Param("ids") Collection<Long> ids);
}

package com.securepay.notification.repository;

import com.securepay.notification.model.StaffAlert;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface StaffAlertRepository extends JpaRepository<StaffAlert, Long> {
    List<StaffAlert> findTop20ByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(String status, Instant now);
}

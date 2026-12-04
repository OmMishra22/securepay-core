package com.securepay.payment.repository;

import com.securepay.payment.model.SagaEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SagaEventRepository extends JpaRepository<SagaEvent, Long> {
    List<SagaEvent> findByTransactionIdOrderByIdAsc(Long transactionId);
}

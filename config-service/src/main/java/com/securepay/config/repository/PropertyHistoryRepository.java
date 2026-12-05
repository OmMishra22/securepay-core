package com.securepay.config.repository;

import com.securepay.config.domain.PropertyHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PropertyHistoryRepository extends JpaRepository<PropertyHistory, Long> {
    List<PropertyHistory> findByModuleAndKeyOrderByIdDesc(String module, String key);
}

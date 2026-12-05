package com.securepay.config.repository;

import com.securepay.config.domain.SysProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface SysPropertyRepository extends JpaRepository<SysProperty, Long> {
    List<SysProperty> findByModuleOrderByKeyAsc(String module);

    List<SysProperty> findAllByOrderByModuleAscKeyAsc();

    Optional<SysProperty> findByModuleAndKey(String module, String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from SysProperty p where p.module = :module and p.key = :key")
    Optional<SysProperty> lockByModuleAndKey(@Param("module") String module, @Param("key") String key);
}

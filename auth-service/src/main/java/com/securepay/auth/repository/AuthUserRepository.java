package com.securepay.auth.repository;

import com.securepay.auth.domain.AuthUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AuthUserRepository extends JpaRepository<AuthUser, Long> {
    Optional<AuthUser> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    Optional<AuthUser> findByCustomerId(Long customerId);

    boolean existsByEmailIgnoreCase(String email);

    Optional<AuthUser> findByGoogleSub(String googleSub);

    @Query("select count(distinct u) from AuthUser u join u.roles r where r.name = :role and u.status = com.securepay.auth.domain.UserStatus.ACTIVE")
    long countActiveWithRole(@Param("role") String role);
}

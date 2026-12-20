package com.securepay.auth.repository;

import com.securepay.auth.domain.EmailVerificationToken;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, Long> {
    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

    Optional<EmailVerificationToken> findFirstByUserIdOrderByIdDesc(Long userId);

    /** Single-use: only the call that flips used_at from NULL wins, so a token cannot be redeemed twice in parallel. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update EmailVerificationToken t set t.usedAt = :now where t.id = :id and t.usedAt is null and t.expiresAt > :now")
    int redeem(@Param("id") Long id, @Param("now") Instant now);

    /** A new link replaces any older unused ones. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update EmailVerificationToken t set t.usedAt = :now where t.userId = :userId and t.usedAt is null")
    int retireOpenTokens(@Param("userId") Long userId, @Param("now") Instant now);
}

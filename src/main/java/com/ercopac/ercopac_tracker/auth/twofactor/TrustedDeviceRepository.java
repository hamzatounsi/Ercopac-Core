package com.ercopac.ercopac_tracker.auth.twofactor;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface TrustedDeviceRepository extends JpaRepository<TrustedDevice, Long> {

    Optional<TrustedDevice> findByTokenHash(String tokenHash);

    @Modifying
    @Query("update TrustedDevice d set d.revokedAt = :now where d.user.id = :userId and d.revokedAt is null")
    int revokeAllOfUser(@Param("userId") Long userId, @Param("now") Instant now);

    @Modifying
    @Query("delete from TrustedDevice d where d.expiresAt < :before or d.revokedAt < :before")
    int deleteExpiredOrRevokedBefore(@Param("before") Instant before);
}

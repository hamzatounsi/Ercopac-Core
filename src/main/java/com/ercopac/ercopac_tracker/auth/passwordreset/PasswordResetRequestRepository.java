package com.ercopac.ercopac_tracker.auth.passwordreset;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface PasswordResetRequestRepository extends JpaRepository<PasswordResetRequest, Long> {

    List<PasswordResetRequest> findByOrganisationIdAndStatusOrderByRequestedAtDesc(
            Long organisationId,
            PasswordResetStatus status
    );

    Optional<PasswordResetRequest> findByToken(String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PasswordResetRequest> findWithLockByToken(String token);

    boolean existsByUser_IdAndStatus(Long userId, PasswordResetStatus status);

    /** After a password change no older reset link or pending request may be used. */
    @Modifying(flushAutomatically = true)
    @Query("update PasswordResetRequest r set r.status = :expired, r.token = null "
            + "where r.user.id = :userId and r.status in :open")
    int expireOpenRequestsOfUser(@Param("userId") Long userId,
                                 @Param("expired") PasswordResetStatus expired,
                                 @Param("open") java.util.Collection<PasswordResetStatus> open);

    long countByOrganisationIdAndStatus(Long organisationId, PasswordResetStatus status);

    Optional<PasswordResetRequest> findFirstByUser_EmailIgnoreCaseAndStatusOrderByApprovedAtDesc(
            String email,
            PasswordResetStatus status
    );
}

package com.ercopac.ercopac_tracker.auth.twofactor;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface TwoFactorChallengeRepository extends JpaRepository<TwoFactorChallenge, Long> {

    /** Row lock so two parallel verify/resend calls on one challenge cannot both pass. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from TwoFactorChallenge c where c.challengeHash = :challengeHash")
    Optional<TwoFactorChallenge> findForUpdateByChallengeHash(@Param("challengeHash") String challengeHash);

    long countByUser_IdAndCreatedAtAfter(Long userId, Instant createdAfter);

    /** A new sign-in replaces the user's previous open challenges: only the latest code works. */
    @Modifying
    @Query("update TwoFactorChallenge c set c.consumedAt = :now where c.user.id = :userId and c.consumedAt is null")
    int consumeOpenChallengesOfUser(@Param("userId") Long userId, @Param("now") Instant now);

    @Modifying
    @Query("delete from TwoFactorChallenge c where c.createdAt < :before")
    int deleteCreatedBefore(@Param("before") Instant before);
}

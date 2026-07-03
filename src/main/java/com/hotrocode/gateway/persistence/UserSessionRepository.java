package com.hotrocode.gateway.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {
    Optional<UserSession> findByRefreshTokenHash(String refreshTokenHash);

    List<UserSession> findByUserIdAndRevokedAtIsNull(UUID userId);

    @Modifying
    @Query("UPDATE UserSession s SET s.revokedAt = :now, s.revokedReason = :reason WHERE s.refreshTokenFamilyId = :familyId AND s.revokedAt IS NULL")
    int revokeFamily(
        @Param("familyId") UUID familyId,
        @Param("reason") String reason,
        @Param("now") Instant now
    );

    @Modifying
    @Query("UPDATE UserSession s SET s.revokedAt = :now, s.revokedReason = :reason WHERE s.userId = :userId AND s.revokedAt IS NULL")
    int revokeAllUserSessions(
        @Param("userId") UUID userId,
        @Param("reason") String reason,
        @Param("now") Instant now
    );
}

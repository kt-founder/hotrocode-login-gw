package com.hotrocode.gateway.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByNormalizedEmailAndDeletedAtIsNull(String normalizedEmail);
    Optional<User> findByUsernameNormalizedAndDeletedAtIsNull(String usernameNormalized);

    @Query("SELECT u FROM User u WHERE (u.normalizedEmail = :identifier OR u.usernameNormalized = :identifier) AND u.deletedAt IS NULL")
    Optional<User> findByIdentifierAndDeletedAtIsNull(@Param("identifier") String identifier);

    boolean existsByNormalizedEmailAndDeletedAtIsNull(String normalizedEmail);
    boolean existsByUsernameNormalizedAndDeletedAtIsNull(String usernameNormalized);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "INSERT INTO user_permission_versions (user_id, version, updated_at) VALUES (:userId, 1, now()) ON CONFLICT (user_id) DO UPDATE SET version = user_permission_versions.version + 1, updated_at = now()", nativeQuery = true)
    void bumpUserPermissionVersion(@Param("userId") UUID userId);
}

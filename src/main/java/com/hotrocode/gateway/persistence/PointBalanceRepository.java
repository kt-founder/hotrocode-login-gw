package com.hotrocode.gateway.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface PointBalanceRepository extends JpaRepository<PointBalanceEntity, UUID> {
    Optional<PointBalanceEntity> findByUserId(UUID userId);
}

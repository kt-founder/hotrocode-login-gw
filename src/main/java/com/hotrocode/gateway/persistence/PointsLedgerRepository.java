package com.hotrocode.gateway.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface PointsLedgerRepository extends JpaRepository<PointsLedgerEntity, UUID> {
}

package com.hotrocode.gateway.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MembershipPlanRepository extends JpaRepository<MembershipPlanEntity, UUID> {
    List<MembershipPlanEntity> findByStatusOrderByPriceCentsAsc(String status);
    Optional<MembershipPlanEntity> findBySlugAndStatus(String slug, String status);
}

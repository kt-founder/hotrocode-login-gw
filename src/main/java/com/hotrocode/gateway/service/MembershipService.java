package com.hotrocode.gateway.service;

import com.hotrocode.gateway.dto.MembershipPlanResponse;
import com.hotrocode.gateway.dto.MembershipStatusResponse;
import com.hotrocode.gateway.exception.BadRequestException;
import com.hotrocode.gateway.exception.ConflictException;
import com.hotrocode.gateway.exception.NotFoundException;
import com.hotrocode.gateway.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class MembershipService {

    private final MembershipPlanRepository planRepository;
    private final MembershipRepository membershipRepository;
    private final PointBalanceRepository balanceRepository;
    private final PointsLedgerRepository ledgerRepository;
    private final UserRepository userRepository;

    public MembershipService(
            MembershipPlanRepository planRepository,
            MembershipRepository membershipRepository,
            PointBalanceRepository balanceRepository,
            PointsLedgerRepository ledgerRepository,
            UserRepository userRepository) {
        this.planRepository = planRepository;
        this.membershipRepository = membershipRepository;
        this.balanceRepository = balanceRepository;
        this.ledgerRepository = ledgerRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<MembershipPlanResponse> listPlans() {
        return planRepository.findByStatusOrderByPriceCentsAsc("active").stream()
                .map(this::toPlanResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public MembershipStatusResponse currentMembership(UUID userId) {
        Instant now = Instant.now();
        return membershipRepository.findActiveByUserId(userId, now).stream()
                .findFirst()
                .flatMap(m -> planRepository.findById(m.getPlanId()).map(plan -> toStatus(m, plan)))
                .orElse(new MembershipStatusResponse(null, null, null, null, null, false));
    }

    @Transactional
    public MembershipStatusResponse subscribe(UUID userId, String planSlug) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "User not found"));

        if (!user.getStatus().canAuthenticate()) {
            throw new BadRequestException("USER_NOT_ELIGIBLE", "User is disabled or not eligible");
        }

        MembershipPlanEntity plan = planRepository.findBySlugAndStatus(planSlug.trim(), "active")
                .orElseThrow(() -> new NotFoundException("PLAN_NOT_FOUND", "Membership plan not found"));

        int price = plan.getPriceCents();
        if (price < 0) {
            throw new BadRequestException("PLAN_INVALID", "Plan price is invalid");
        }

        Instant now = Instant.now();
        membershipRepository.findActiveByUserId(userId, now).stream().findFirst().ifPresent(existing -> {
            throw new ConflictException("MEMBERSHIP_ACTIVE", "You already have an active membership");
        });

        // Debit points from wallet if price > 0
        if (price > 0) {
            PointBalanceEntity balance = balanceRepository.findByUserId(userId)
                    .orElseGet(() -> {
                        PointBalanceEntity newBalance = new PointBalanceEntity();
                        newBalance.setId(UUID.randomUUID());
                        newBalance.setUserId(userId);
                        newBalance.setBalancePoints(0L);
                        return balanceRepository.save(newBalance);
                    });

            if (balance.getBalancePoints() < price) {
                throw new ConflictException("INSUFFICIENT_POINTS", "Insufficient point balance");
            }

            // Adjust and save balance
            balance.adjustBalance(-price);
            balanceRepository.save(balance);

            // Record transaction in ledger
            PointsLedgerEntity ledger = new PointsLedgerEntity();
            ledger.setId(UUID.randomUUID());
            ledger.setUserId(userId);
            ledger.setDelta(-price);
            ledger.setReason("Membership: " + plan.getName());
            ledger.setSourceType("membership");
            ledger.setSourceId(plan.getId());
            ledgerRepository.save(ledger);
        }

        int durationDays = MembershipFeatures.durationDays(plan.getFeaturesJson(), 30);
        Instant endsAt = now.plus(durationDays, ChronoUnit.DAYS);

        MembershipEntity membership = new MembershipEntity();
        membership.setId(UUID.randomUUID());
        membership.setUserId(userId);
        membership.setPlanId(plan.getId());
        membership.setStatus("active");
        membership.setStartsAt(now);
        membership.setCurrentPeriodStart(now);
        membership.setCurrentPeriodEnd(endsAt);
        membership.setLockVersion(0);
        membership.setCreatedAt(now);
        membership.setUpdatedAt(now);
        membership = membershipRepository.save(membership);

        return toStatus(membership, plan);
    }

    private MembershipPlanResponse toPlanResponse(MembershipPlanEntity plan) {
        return new MembershipPlanResponse(
                plan.getId(),
                plan.getSlug(),
                plan.getName(),
                plan.getDescription(),
                plan.getPriceCents(),
                plan.getCurrency(),
                plan.getBillingInterval(),
                MembershipFeatures.roleSlug(plan.getFeaturesJson()),
                MembershipFeatures.durationDays(plan.getFeaturesJson(), 30),
                plan.getImageUrl());
    }

    private MembershipStatusResponse toStatus(MembershipEntity membership, MembershipPlanEntity plan) {
        return new MembershipStatusResponse(
                membership.getId(),
                plan.getSlug(),
                plan.getName(),
                MembershipFeatures.roleSlug(plan.getFeaturesJson()),
                membership.getCurrentPeriodEnd(),
                "active".equals(membership.getStatus()));
    }
}

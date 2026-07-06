package com.hotrocode.gateway.dto;

import com.hotrocode.gateway.persistence.UserStatus;
import java.time.Instant;
import java.util.UUID;

public record AuthenticatedUserResponse(
    UUID id,
    String email,
    String username,
    String displayName,
    UserStatus status,
    boolean emailVerified,
    String membershipPlan,
    Instant membershipExpiresAt
) {}

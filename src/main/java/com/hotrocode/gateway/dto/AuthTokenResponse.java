package com.hotrocode.gateway.dto;

import java.time.Instant;
import java.util.UUID;

public record AuthTokenResponse(
    String tokenType,
    String accessToken,
    String refreshToken,
    Instant accessTokenExpiresAt,
    Instant refreshTokenExpiresAt,
    Instant issuedAt,
    UUID sessionId,
    AuthenticatedUserResponse user
) {}

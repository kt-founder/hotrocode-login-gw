package com.hotrocode.gateway.dto;

import com.hotrocode.gateway.persistence.UserStatus;
import java.util.UUID;

public record RegisterResponse(
    UUID id,
    String email,
    String username,
    String displayName,
    UserStatus status,
    boolean emailVerified,
    String verificationToken // Added for easier testing/verification
) {}

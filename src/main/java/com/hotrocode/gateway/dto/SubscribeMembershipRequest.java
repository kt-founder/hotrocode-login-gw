package com.hotrocode.gateway.dto;

import jakarta.validation.constraints.NotBlank;

public record SubscribeMembershipRequest(
        @NotBlank(message = "Plan slug is required") String planSlug
) {}

package com.hotrocode.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

@ConfigurationProperties(prefix = "auth")
public record AuthProperties(
        String issuer,
        String audience,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        String refreshTokenHashPepper,
        Cookie cookie,
        Jwt jwt
) {
    public record Cookie(boolean secure, String sameSite, String accessName, String refreshName) {}
    public record Jwt(String keyId, String privateKeyLocation, String publicKeyLocation) {}
}

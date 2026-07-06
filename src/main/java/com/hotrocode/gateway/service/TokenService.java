package com.hotrocode.gateway.service;

import com.hotrocode.gateway.config.AuthProperties;
import com.hotrocode.gateway.exception.UnauthorizedException;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.*;

@Service
public class TokenService {
    private final AuthProperties properties;
    private final RSAPublicKey publicKey;
    private final RSAPrivateKey privateKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public TokenService(AuthProperties properties, ResourceLoader resourceLoader) throws Exception {
        this.properties = properties;

        try (InputStream pubStream = resourceLoader.getResource(properties.jwt().publicKeyLocation()).getInputStream();
             InputStream privStream = resourceLoader.getResource(properties.jwt().privateKeyLocation()).getInputStream()) {
            this.publicKey = RsaKeyConverters.x509().convert(pubStream);
            this.privateKey = RsaKeyConverters.pkcs8().convert(privStream);
        }
    }

    public static class TokenPair {
        private final String accessToken;
        private final String refreshToken;
        private final String refreshTokenHash;
        private final UUID accessTokenJti;
        private final UUID refreshTokenJti;
        private final Instant issuedAt;
        private final Instant accessExpiresAt;
        private final Instant refreshExpiresAt;

        public TokenPair(String accessToken, String refreshToken, String refreshTokenHash,
                         UUID accessTokenJti, UUID refreshTokenJti, Instant issuedAt,
                         Instant accessExpiresAt, Instant refreshExpiresAt) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
            this.refreshTokenHash = refreshTokenHash;
            this.accessTokenJti = accessTokenJti;
            this.refreshTokenJti = refreshTokenJti;
            this.issuedAt = issuedAt;
            this.accessExpiresAt = accessExpiresAt;
            this.refreshExpiresAt = refreshExpiresAt;
        }

        public String getAccessToken() { return accessToken; }
        public String getRefreshToken() { return refreshToken; }
        public String getRefreshTokenHash() { return refreshTokenHash; }
        public UUID getAccessTokenJti() { return accessTokenJti; }
        public UUID getRefreshTokenJti() { return refreshTokenJti; }
        public Instant getIssuedAt() { return issuedAt; }
        public Instant getAccessExpiresAt() { return accessExpiresAt; }
        public Instant getRefreshExpiresAt() { return refreshExpiresAt; }
    }

    public TokenPair generateTokenPair(UUID userId, String username, String membershipPlan, Instant membershipExpiresAt, UUID sessionId) {
        Instant now = Instant.now();
        Instant accessExpiresAt = now.plus(properties.accessTokenTtl());
        Instant refreshExpiresAt = now.plus(properties.refreshTokenTtl());

        UUID accessTokenJti = UUID.randomUUID();
        UUID refreshTokenJti = UUID.randomUUID();

        try {
            JWSSigner signer = new RSASSASigner(privateKey);
            JWTClaimsSet claimsSet = new JWTClaimsSet.Builder()
                    .issuer(properties.issuer())
                    .audience(properties.audience())
                    .subject(userId.toString())
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(accessExpiresAt))
                    .jwtID(accessTokenJti.toString())
                    .claim("preferred_username", username)
                    .claim("membership_plan", membershipPlan)
                    .claim("membership_expires_at", membershipExpiresAt != null ? membershipExpiresAt.getEpochSecond() : null)
                    .claim("perm_v", 1)
                    .claim("sid", sessionId.toString())
                    .claim("typ", "access")
                    .build();

            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(properties.jwt().keyId())
                    .build();

            SignedJWT signedJWT = new SignedJWT(header, claimsSet);
            signedJWT.sign(signer);
            String accessToken = signedJWT.serialize();

            String refreshToken = generateOpaqueToken();
            String refreshTokenHash = hashRefreshToken(refreshToken);

            return new TokenPair(
                    accessToken,
                    refreshToken,
                    refreshTokenHash,
                    accessTokenJti,
                    refreshTokenJti,
                    now,
                    accessExpiresAt,
                    refreshExpiresAt
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate token pair", ex);
        }
    }

    public JWTClaimsSet verifyAccessToken(String token) {
        try {
            SignedJWT signedJWT = SignedJWT.parse(token);
            JWSVerifier verifier = new RSASSAVerifier(publicKey);
            if (!signedJWT.verify(verifier)) {
                throw new UnauthorizedException("TOKEN_INVALID", "Access token signature verification failed");
            }

            JWTClaimsSet claims = signedJWT.getJWTClaimsSet();
            Instant now = Instant.now();
            if (claims.getExpirationTime() == null || claims.getExpirationTime().before(Date.from(now))) {
                throw new UnauthorizedException("TOKEN_EXPIRED", "Access token is expired");
            }
            if (!properties.issuer().equals(claims.getIssuer())) {
                throw new UnauthorizedException("TOKEN_INVALID", "Issuer does not match");
            }

            return claims;
        } catch (UnauthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new UnauthorizedException("TOKEN_INVALID", "Invalid access token: " + ex.getMessage());
        }
    }

    public String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String hashRefreshToken(String token) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.refreshTokenHashPepper().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] result = mac.doFinal(token.getBytes(StandardCharsets.UTF_8));
            
            StringBuilder sb = new StringBuilder();
            for (byte b : result) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash refresh token", ex);
        }
    }

    public String extractToken(jakarta.servlet.http.HttpServletRequest httpRequest) {
        String token = null;
        if (httpRequest.getCookies() != null) {
            token = java.util.Arrays.stream(httpRequest.getCookies())
                    .filter(c -> properties.cookie().accessName().equals(c.getName()))
                    .map(jakarta.servlet.http.Cookie::getValue)
                    .findFirst()
                    .orElse(null);
        }
        if (token == null) {
            String authHeader = httpRequest.getHeader(org.springframework.http.HttpHeaders.AUTHORIZATION);
            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                token = authHeader.substring(7);
            }
        }
        return token;
    }

    public UUID resolveUserId(jakarta.servlet.http.HttpServletRequest httpRequest) {
        String token = extractToken(httpRequest);
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("TOKEN_INVALID", "Authentication token is required");
        }
        JWTClaimsSet claims = verifyAccessToken(token);
        try {
            return UUID.fromString(claims.getSubject());
        } catch (Exception ex) {
            throw new UnauthorizedException("TOKEN_INVALID", "Invalid subject in access token");
        }
    }
}

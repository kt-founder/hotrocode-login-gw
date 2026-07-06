package com.hotrocode.gateway.service;

import com.hotrocode.gateway.dto.*;
import com.hotrocode.gateway.exception.*;
import com.hotrocode.gateway.persistence.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final EmailVerificationTokenRepository emailVerificationTokenRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final MembershipRepository membershipRepository;
    private final MembershipPlanRepository membershipPlanRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;

    public AuthService(UserRepository userRepository,
                       UserSessionRepository userSessionRepository,
                       EmailVerificationTokenRepository emailVerificationTokenRepository,
                       PasswordResetTokenRepository passwordResetTokenRepository,
                       MembershipRepository membershipRepository,
                       MembershipPlanRepository membershipPlanRepository,
                       PasswordEncoder passwordEncoder,
                       TokenService tokenService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.emailVerificationTokenRepository = emailVerificationTokenRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.membershipRepository = membershipRepository;
        this.membershipPlanRepository = membershipPlanRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        String emailNorm = request.email().trim().toLowerCase();
        String usernameNorm = request.username().trim().toLowerCase();

        if (userRepository.existsByNormalizedEmailAndDeletedAtIsNull(emailNorm) ||
                userRepository.existsByUsernameNormalizedAndDeletedAtIsNull(usernameNorm)) {
            throw new ConflictException("USER_ALREADY_EXISTS", "Email or username is already used");
        }

        UUID userId = UUID.randomUUID();
        String passHash = passwordEncoder.encode(request.password());

        // 1. Create User
        User user = new User();
        user.setId(userId);
        user.setUsername(request.username().trim());
        user.setUsernameNormalized(usernameNorm);
        user.setEmail(request.email().trim());
        user.setNormalizedEmail(emailNorm);
        user.setPasswordHash(passHash);
        user.setDisplayName(request.displayName().trim());
        user.setCampus(request.campus() == null ? null : request.campus().trim());
        user.setStatus(UserStatus.PENDING_EMAIL_VERIFICATION);
        user.setEmailVerified(false);
        user.setRolesJson("[\"USER\"]");
        
        user = userRepository.save(user);

        // 2. Bump permission version
        userRepository.bumpUserPermissionVersion(userId);

        // 3. Create Verification Token
        String token = tokenService.generateOpaqueToken();
        String tokenHash = tokenService.hashRefreshToken(token);
        Instant expiresAt = Instant.now().plusSeconds(24 * 60 * 60); // 24 hours

        EmailVerificationToken evt = new EmailVerificationToken();
        evt.setId(UUID.randomUUID());
        evt.setUserId(userId);
        evt.setTokenHash(tokenHash);
        evt.setExpiresAt(expiresAt);
        emailVerificationTokenRepository.save(evt);

        System.out.println("[VERIFICATION TOKEN] User: " + user.getEmail() + ", Token: " + token);

        return new RegisterResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getDisplayName(),
                user.getStatus(),
                user.isEmailVerified(),
                token
        );
    }

    @Transactional
    public AuthTokenResponse login(LoginRequest request, String ipAddress, String userAgent) {
        String identifierNorm = request.identifier().trim().toLowerCase();

        User user = userRepository.findByIdentifierAndDeletedAtIsNull(identifierNorm)
                .orElseThrow(() -> new UnauthorizedException("INVALID_CREDENTIALS", "Invalid email/username or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("INVALID_CREDENTIALS", "Invalid email/username or password");
        }

        if (!user.getStatus().canAuthenticate()) {
            throw new ForbiddenException("USER_DISABLED", "User account is disabled");
        }

        if (user.isEmailVerificationRequired() && !user.isEmailVerified()) {
            throw new ForbiddenException("EMAIL_NOT_VERIFIED", "Email verification is required before login");
        }

        MembershipEntity activeMembership = getActiveMembership(user.getId());
        String planSlug = getMembershipPlanSlug(activeMembership);
        Instant membershipExpiresAt = activeMembership == null ? null : activeMembership.getCurrentPeriodEnd();

        UUID sessionId = UUID.randomUUID();
        TokenService.TokenPair pair = tokenService.generateTokenPair(
                user.getId(), user.getUsername(), planSlug, membershipExpiresAt, sessionId);

        // Save session in DB
        UserSession session = new UserSession();
        session.setId(sessionId);
        session.setUserId(user.getId());
        session.setRefreshTokenHash(pair.getRefreshTokenHash());
        session.setRefreshTokenFamilyId(sessionId); // initial family ID is sessionId
        session.setRefreshTokenJti(pair.getRefreshTokenJti());
        session.setAccessTokenJti(pair.getAccessTokenJti());
        session.setIssuedAt(pair.getIssuedAt());
        session.setAccessExpiresAt(pair.getAccessExpiresAt());
        session.setRefreshExpiresAt(pair.getRefreshExpiresAt());
        session.setIpAddress(ipAddress);
        session.setUserAgent(userAgent);
        userSessionRepository.save(session);

        // Update user activity
        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        AuthenticatedUserResponse userResponse = new AuthenticatedUserResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getDisplayName(),
                user.getStatus(),
                user.isEmailVerified(),
                planSlug,
                membershipExpiresAt
        );

        return new AuthTokenResponse(
                "Bearer",
                pair.getAccessToken(),
                pair.getRefreshToken(),
                pair.getAccessExpiresAt(),
                pair.getRefreshExpiresAt(),
                pair.getIssuedAt(),
                sessionId,
                userResponse
        );
    }

    @Transactional
    public AuthTokenResponse refresh(String refreshToken, String ipAddress, String userAgent) {
        String hash = tokenService.hashRefreshToken(refreshToken);

        UserSession oldSession = userSessionRepository.findByRefreshTokenHash(hash)
                .orElseThrow(() -> new UnauthorizedException("TOKEN_INVALID", "Refresh token is invalid"));

        Instant now = Instant.now();

        // Reuse detection / revocation
        if (oldSession.getRevokedAt() != null) {
            // Check grace period (rotated within 10s)
            if ("ROTATED".equals(oldSession.getRevokedReason()) &&
                    oldSession.getRevokedAt().plusSeconds(10).isAfter(now)) {
                
                // Return latest replacing session details
                UserSession replacing = userSessionRepository.findById(oldSession.getReplacedBySessionId())
                        .orElseThrow(() -> new UnauthorizedException("TOKEN_INVALID", "Replacing session not found"));
                
                User user = userRepository.findById(replacing.getUserId())
                        .orElseThrow(() -> new UnauthorizedException("SESSION_REVOKED", "Session is no longer valid"));
                
                return createNewSessionForUser(user, replacing.getRefreshTokenFamilyId(), ipAddress, userAgent);
            }

            // Revoke family
            userSessionRepository.revokeFamily(oldSession.getRefreshTokenFamilyId(), "REFRESH_REUSE_DETECTED", now);
            throw new UnauthorizedException("REFRESH_REUSE_DETECTED", "Refresh token reuse detected");
        }

        if (oldSession.getRefreshExpiresAt().isBefore(now)) {
            throw new UnauthorizedException("TOKEN_EXPIRED", "Refresh token is expired");
        }

        User user = userRepository.findById(oldSession.getUserId())
                .orElseThrow(() -> new UnauthorizedException("SESSION_REVOKED", "Session is no longer valid"));

        if (!user.getStatus().canAuthenticate()) {
            throw new UnauthorizedException("SESSION_REVOKED", "Session is no longer valid");
        }

        MembershipEntity activeMembership = getActiveMembership(user.getId());
        String planSlug = getMembershipPlanSlug(activeMembership);
        Instant membershipExpiresAt = activeMembership == null ? null : activeMembership.getCurrentPeriodEnd();

        // Generate new pair
        UUID newSessionId = UUID.randomUUID();
        TokenService.TokenPair pair = tokenService.generateTokenPair(
                user.getId(), user.getUsername(), planSlug, membershipExpiresAt, newSessionId);

        // Save new session
        UserSession session = new UserSession();
        session.setId(newSessionId);
        session.setUserId(user.getId());
        session.setRefreshTokenHash(pair.getRefreshTokenHash());
        session.setRefreshTokenFamilyId(oldSession.getRefreshTokenFamilyId()); // retain family
        session.setRefreshTokenJti(pair.getRefreshTokenJti());
        session.setAccessTokenJti(pair.getAccessTokenJti());
        session.setIssuedAt(pair.getIssuedAt());
        session.setAccessExpiresAt(pair.getAccessExpiresAt());
        session.setRefreshExpiresAt(pair.getRefreshExpiresAt());
        session.setIpAddress(ipAddress);
        session.setUserAgent(userAgent);
        userSessionRepository.save(session);

        // Revoke old session
        oldSession.replaceWith(newSessionId, "ROTATED", now);
        userSessionRepository.save(oldSession);

        AuthenticatedUserResponse userResponse = new AuthenticatedUserResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getDisplayName(),
                user.getStatus(),
                user.isEmailVerified(),
                planSlug,
                membershipExpiresAt
        );

        return new AuthTokenResponse(
                "Bearer",
                pair.getAccessToken(),
                pair.getRefreshToken(),
                pair.getAccessExpiresAt(),
                pair.getRefreshExpiresAt(),
                pair.getIssuedAt(),
                newSessionId,
                userResponse
        );
    }

    @Transactional
    public void logout(String refreshToken) {
        String hash = tokenService.hashRefreshToken(refreshToken);
        userSessionRepository.findByRefreshTokenHash(hash).ifPresent(session -> {
            session.revoke("LOGOUT", Instant.now());
            userSessionRepository.save(session);
        });
    }

    @Transactional
    public AuthenticatedUserResponse verifyEmail(String token) {
        String hash = tokenService.hashRefreshToken(token);

        EmailVerificationToken evt = emailVerificationTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new UnauthorizedException("TOKEN_INVALID", "Verification token is invalid"));

        Instant now = Instant.now();
        if (!evt.isActive(now)) {
            throw new UnauthorizedException("TOKEN_EXPIRED", "Verification token is expired or already consumed");
        }

        // Consume verification token
        evt.setConsumedAt(now);
        emailVerificationTokenRepository.save(evt);

        // Activate User
        User user = userRepository.findById(evt.getUserId())
                .orElseThrow(() -> new UnauthorizedException("TOKEN_INVALID", "User associated with token not found"));
        user.setEmailVerified(true);
        user.setEmailVerifiedAt(now);
        user.setStatus(UserStatus.ACTIVE);
        user.setUpdatedAt(now);
        userRepository.save(user);

        MembershipEntity activeMembership = getActiveMembership(user.getId());
        String planSlug = getMembershipPlanSlug(activeMembership);
        Instant membershipExpiresAt = activeMembership == null ? null : activeMembership.getCurrentPeriodEnd();

        return new AuthenticatedUserResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getDisplayName(),
                user.getStatus(),
                user.isEmailVerified(),
                planSlug,
                membershipExpiresAt
        );
    }

    @Transactional
    public String forgotPassword(String email) {
        String emailNorm = email.trim().toLowerCase();
        
        User user = userRepository.findByNormalizedEmailAndDeletedAtIsNull(emailNorm).orElse(null);
        if (user == null) {
            return null; // Return null to prevent user enumeration
        }

        String token = tokenService.generateOpaqueToken();
        String tokenHash = tokenService.hashRefreshToken(token);
        Instant expiresAt = Instant.now().plusSeconds(60 * 60); // 1 hour

        PasswordResetToken prt = new PasswordResetToken();
        prt.setId(UUID.randomUUID());
        prt.setUserId(user.getId());
        prt.setTokenHash(tokenHash);
        prt.setExpiresAt(expiresAt);
        prt.setPurpose("RESET_PASSWORD");
        passwordResetTokenRepository.save(prt);

        System.out.println("[PASSWORD RESET TOKEN] User: " + user.getEmail() + ", Token: " + token);
        return token;
    }

    @Transactional
    public void resetPassword(String token, String passwordNew) {
        String hash = tokenService.hashRefreshToken(token);

        PasswordResetToken prt = passwordResetTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new UnauthorizedException("TOKEN_INVALID", "Reset token is invalid"));

        Instant now = Instant.now();
        if (!prt.isActive(now)) {
            throw new UnauthorizedException("TOKEN_EXPIRED", "Reset token is expired or already consumed");
        }

        // Consume reset token
        prt.setConsumedAt(now);
        passwordResetTokenRepository.save(prt);

        // Update password
        User user = userRepository.findById(prt.getUserId())
                .orElseThrow(() -> new UnauthorizedException("TOKEN_INVALID", "User not found"));
        user.setPasswordHash(passwordEncoder.encode(passwordNew));
        user.setPasswordChangedAt(now);
        user.setUpdatedAt(now);
        userRepository.save(user);

        // Invalidate all user sessions
        userSessionRepository.revokeAllUserSessions(user.getId(), "PASSWORD_CHANGED", now);
    }

    private AuthTokenResponse createNewSessionForUser(User user, UUID familyId, String ipAddress, String userAgent) {
        UUID sessionId = UUID.randomUUID();
        MembershipEntity activeMembership = getActiveMembership(user.getId());
        String planSlug = getMembershipPlanSlug(activeMembership);
        Instant membershipExpiresAt = activeMembership == null ? null : activeMembership.getCurrentPeriodEnd();

        TokenService.TokenPair pair = tokenService.generateTokenPair(
                user.getId(), user.getUsername(), planSlug, membershipExpiresAt, sessionId);

        UserSession session = new UserSession();
        session.setId(sessionId);
        session.setUserId(user.getId());
        session.setRefreshTokenHash(pair.getRefreshTokenHash());
        session.setRefreshTokenFamilyId(familyId);
        session.setRefreshTokenJti(pair.getRefreshTokenJti());
        session.setAccessTokenJti(pair.getAccessTokenJti());
        session.setIssuedAt(pair.getIssuedAt());
        session.setAccessExpiresAt(pair.getAccessExpiresAt());
        session.setRefreshExpiresAt(pair.getRefreshExpiresAt());
        session.setIpAddress(ipAddress);
        session.setUserAgent(userAgent);
        userSessionRepository.save(session);

        AuthenticatedUserResponse userResponse = new AuthenticatedUserResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getDisplayName(),
                user.getStatus(),
                user.isEmailVerified(),
                planSlug,
                membershipExpiresAt
        );

        return new AuthTokenResponse(
                "Bearer",
                pair.getAccessToken(),
                pair.getRefreshToken(),
                pair.getAccessExpiresAt(),
                pair.getRefreshExpiresAt(),
                pair.getIssuedAt(),
                sessionId,
                userResponse
        );
    }

    private MembershipEntity getActiveMembership(UUID userId) {
        return membershipRepository.findActiveByUserId(userId, Instant.now()).stream()
                .findFirst()
                .orElse(null);
    }

    private String getMembershipPlanSlug(MembershipEntity activeMembership) {
        if (activeMembership == null) {
            return null;
        }
        return membershipPlanRepository.findById(activeMembership.getPlanId())
                .map(MembershipPlanEntity::getSlug)
                .orElse(null);
    }
}

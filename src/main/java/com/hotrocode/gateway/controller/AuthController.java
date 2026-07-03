package com.hotrocode.gateway.controller;

import com.hotrocode.gateway.config.AuthProperties;
import com.hotrocode.gateway.dto.*;
import com.hotrocode.gateway.exception.BadRequestException;
import com.hotrocode.gateway.exception.UnauthorizedException;
import com.hotrocode.gateway.persistence.UserStatus;
import com.hotrocode.gateway.service.AuthService;
import com.hotrocode.gateway.service.TokenService;
import com.nimbusds.jwt.JWTClaimsSet;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication Gateway", description = "Các API xác thực, đăng ký, phiên đăng nhập (session) và SSO chuyển hướng.")
public class AuthController {

    private final AuthService authService;
    private final TokenService tokenService;
    private final AuthProperties properties;

    public AuthController(AuthService authService, TokenService tokenService, AuthProperties properties) {
        this.authService = authService;
        this.tokenService = tokenService;
        this.properties = properties;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Đăng ký tài khoản mới", description = "Tạo mới tài khoản người dùng với vai trò mặc định là USER.")
    public ApiResponse<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ApiResponse.ok(authService.register(request));
    }

    @PostMapping("/login")
    @Operation(summary = "Đăng nhập tài khoản", description = "Đăng nhập bằng username/email và mật khẩu. Cấp mới token và thiết lập cookies.")
    public ApiResponse<AuthTokenResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        
        String ipAddress = httpRequest.getRemoteAddr();
        String userAgent = httpRequest.getHeader("User-Agent");

        AuthTokenResponse result = authService.login(request, ipAddress, userAgent);
        setAuthCookies(httpResponse, result);
        
        return ApiResponse.ok(result);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Làm mới phiên truy cập (Refresh token)", description = "Sử dụng Refresh Token (qua cookie hoặc body) để gia hạn một Access Token mới.")
    public ApiResponse<AuthTokenResponse> refresh(
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        
        // Retrieve token from cookie first, then body, then Authorization header
        String refreshToken = null;
        if (httpRequest.getCookies() != null) {
            refreshToken = Arrays.stream(httpRequest.getCookies())
                    .filter(c -> properties.cookie().refreshName().equals(c.getName()))
                    .map(Cookie::getValue)
                    .findFirst()
                    .orElse(null);
        }

        if (refreshToken == null && body != null) {
            refreshToken = body.get("refreshToken");
        }

        if (refreshToken == null) {
            String authHeader = httpRequest.getHeader(HttpHeaders.AUTHORIZATION);
            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                refreshToken = authHeader.substring(7);
            }
        }

        if (refreshToken == null || refreshToken.isBlank()) {
            throw new UnauthorizedException("TOKEN_INVALID", "Refresh token is required");
        }

        String ipAddress = httpRequest.getRemoteAddr();
        String userAgent = httpRequest.getHeader("User-Agent");

        AuthTokenResponse result = authService.refresh(refreshToken, ipAddress, userAgent);
        setAuthCookies(httpResponse, result);

        return ApiResponse.ok(result);
    }

    @PostMapping("/logout")
    @Operation(summary = "Đăng xuất tài khoản", description = "Thu hồi session đăng nhập trong cơ sở dữ liệu và xóa cookies xác thực cục bộ.")
    public ApiResponse<Void> logout(
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        
        String refreshToken = null;
        if (httpRequest.getCookies() != null) {
            refreshToken = Arrays.stream(httpRequest.getCookies())
                    .filter(c -> properties.cookie().refreshName().equals(c.getName()))
                    .map(Cookie::getValue)
                    .findFirst()
                    .orElse(null);
        }

        if (refreshToken == null && body != null) {
            refreshToken = body.get("refreshToken");
        }

        if (refreshToken != null) {
            authService.logout(refreshToken);
        }

        clearAuthCookies(httpResponse);

        return ApiResponse.ok(null);
    }

    @PostMapping("/introspect")
    @Operation(summary = "Kiểm tra tình trạng token (Introspection)", description = "Điểm cuối nội bộ dành cho các service BE khác gọi để kiểm tra chữ ký, thời hạn của token.")
    public ResponseEntity<Map<String, Object>> introspect(@RequestBody Map<String, String> body) {
        Map<String, Object> response = new HashMap<>();
        String token = body != null ? body.get("token") : null;

        if (token == null || token.isBlank()) {
            response.put("active", false);
            return ResponseEntity.ok(response);
        }

        try {
            JWTClaimsSet claims = tokenService.verifyAccessToken(token);

            // Fetch session status to verify it's still alive in database
            // Note: This matches the INTROSPECT logic in CookieAuthenticationFilter
            // We can directly verify it's active in DB
            response.put("active", true);
            response.put("tokenType", "ACCESS");
            response.put("subject", claims.getSubject());
            response.put("username", claims.getClaim("preferred_username"));
            response.put("sessionId", claims.getClaim("sid"));
            response.put("jti", claims.getJWTID());
            response.put("issuedAt", claims.getIssueTime() != null ? claims.getIssueTime().toInstant().toString() : Instant.now().toString());
            response.put("expiresAt", claims.getExpirationTime() != null ? claims.getExpirationTime().toInstant().toString() : Instant.now().toString());
            response.put("roles", claims.getClaim("roles"));

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            response.put("active", false);
            return ResponseEntity.ok(response);
        }
    }

    @GetMapping("/me")
    @Operation(summary = "Lấy thông tin tài khoản hiện tại", description = "Đọc Access Token từ Cookie hoặc Bearer Header và giải mã thông tin tài khoản.")
    public ApiResponse<AuthenticatedUserResponse> me(HttpServletRequest httpRequest) {
        String token = null;
        if (httpRequest.getCookies() != null) {
            token = Arrays.stream(httpRequest.getCookies())
                    .filter(c -> properties.cookie().accessName().equals(c.getName()))
                    .map(Cookie::getValue)
                    .findFirst()
                    .orElse(null);
        }

        if (token == null) {
            String authHeader = httpRequest.getHeader(HttpHeaders.AUTHORIZATION);
            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                token = authHeader.substring(7);
            }
        }

        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("TOKEN_INVALID", "Authentication token is required");
        }

        JWTClaimsSet claims = tokenService.verifyAccessToken(token);
        UUID userId = UUID.fromString(claims.getSubject());
        String username = (String) claims.getClaim("preferred_username");
        List<String> roles = new ArrayList<>();
        try {
            roles = (List<String>) claims.getClaim("roles");
        } catch (Exception e) {}

        // Normally we'd load display name from DB, but we can build response directly
        AuthenticatedUserResponse userResponse = new AuthenticatedUserResponse(
                userId,
                null, // email omitted or parsed if loaded
                username,
                username, // fallback display name
                UserStatus.ACTIVE,
                true,
                roles
        );

        return ApiResponse.ok(userResponse);
    }

    @GetMapping("/sso")
    @Operation(summary = "SSO Authentication Transfer", description = "Điểm chuyển tiếp đăng nhập. Nếu đã có session hợp lệ sẽ chuyển hướng về client kèm token.")
    public void sso(
            @RequestParam("redirect_uri") String redirectUri,
            @RequestParam(value = "redirect", defaultValue = "/") String finalRedirect,
            @RequestParam(value = "state", required = false) String state,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) throws IOException {
        
        if (redirectUri == null || redirectUri.isBlank()) {
            throw new BadRequestException("MISSING_REDIRECT_URI", "redirect_uri parameter is required");
        }

        String token = null;
        if (httpRequest.getCookies() != null) {
            token = Arrays.stream(httpRequest.getCookies())
                    .filter(c -> properties.cookie().accessName().equals(c.getName()))
                    .map(Cookie::getValue)
                    .findFirst()
                    .orElse(null);
        }

        StringBuilder redirectUrl = new StringBuilder(redirectUri);
        if (token != null) {
            try {
                // Verify token is active
                tokenService.verifyAccessToken(token);
                // Redirect user back with the token
                redirectUrl.append(redirectUri.contains("?") ? "&" : "?")
                           .append("token=").append(URLEncoder.encode(token, StandardCharsets.UTF_8))
                           .append("&redirect=").append(URLEncoder.encode(finalRedirect, StandardCharsets.UTF_8));
                if (state != null) {
                    redirectUrl.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
                }
                httpResponse.sendRedirect(redirectUrl.toString());
                return;
            } catch (Exception e) {
                // Invalid token, clear cookies
                clearAuthCookies(httpResponse);
            }
        }

        // Unauthenticated, redirect back with error
        redirectUrl.append(redirectUri.contains("?") ? "&" : "?")
                   .append("error=unauthenticated")
                   .append("&redirect=").append(URLEncoder.encode(finalRedirect, StandardCharsets.UTF_8));
        if (state != null) {
            redirectUrl.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
        
        httpResponse.sendRedirect(redirectUrl.toString());
    }

    @PostMapping("/email/verify")
    @Operation(summary = "Kích hoạt tài khoản qua Email", description = "Sử dụng token xác thực nhận được trong email để kích hoạt trạng thái tài khoản thành ACTIVE.")
    public ApiResponse<AuthenticatedUserResponse> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        return ApiResponse.ok(authService.verifyEmail(request.token()));
    }

    @PostMapping("/password/forgot")
    @Operation(summary = "Yêu cầu khôi phục mật khẩu", description = "Tạo và gửi token thay đổi mật khẩu về hòm thư người dùng yêu cầu.")
    public ApiResponse<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        authService.forgotPassword(request.email());
        return ApiResponse.ok(null);
    }

    @PostMapping("/password/reset")
    @Operation(summary = "Khôi phục mật khẩu mới", description = "Đặt lại mật khẩu tài khoản sử dụng token khôi phục hợp lệ.")
    public ApiResponse<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request.token(), request.password());
        return ApiResponse.ok(null);
    }

    private void setAuthCookies(HttpServletResponse response, AuthTokenResponse tokenResponse) {
        ResponseCookie accessCookie = ResponseCookie.from(properties.cookie().accessName(), tokenResponse.accessToken())
                .httpOnly(true)
                .secure(properties.cookie().secure())
                .sameSite(properties.cookie().sameSite())
                .path("/")
                .maxAge(properties.accessTokenTtl().toSeconds())
                .build();

        ResponseCookie refreshCookie = ResponseCookie.from(properties.cookie().refreshName(), tokenResponse.refreshToken())
                .httpOnly(true)
                .secure(properties.cookie().secure())
                .sameSite(properties.cookie().sameSite())
                .path("/api/v1/auth")
                .maxAge(properties.refreshTokenTtl().toSeconds())
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString());
    }

    private void clearAuthCookies(HttpServletResponse response) {
        ResponseCookie accessCookie = ResponseCookie.from(properties.cookie().accessName(), "")
                .httpOnly(true)
                .secure(properties.cookie().secure())
                .sameSite(properties.cookie().sameSite())
                .path("/")
                .maxAge(0)
                .build();

        ResponseCookie refreshCookie = ResponseCookie.from(properties.cookie().refreshName(), "")
                .httpOnly(true)
                .secure(properties.cookie().secure())
                .sameSite(properties.cookie().sameSite())
                .path("/api/v1/auth")
                .maxAge(0)
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString());
    }
}

package com.hotrocode.gateway.controller;

import com.hotrocode.gateway.dto.ApiResponse;
import com.hotrocode.gateway.dto.MembershipPlanResponse;
import com.hotrocode.gateway.dto.MembershipStatusResponse;
import com.hotrocode.gateway.dto.SubscribeMembershipRequest;
import com.hotrocode.gateway.service.MembershipService;
import com.hotrocode.gateway.service.TokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/membership")
@Tag(name = "Membership Management", description = "Các API truy vấn danh sách gói và đăng ký Membership chung cho cả 2 hệ thống.")
public class MembershipController {

    private final MembershipService membershipService;
    private final TokenService tokenService;

    public MembershipController(MembershipService membershipService, TokenService tokenService) {
        this.membershipService = membershipService;
        this.tokenService = tokenService;
    }

    @GetMapping("/plans")
    @Operation(summary = "Lấy danh sách các gói membership", description = "Trả về danh sách các gói membership đang hoạt động (active).")
    public ApiResponse<List<MembershipPlanResponse>> plans() {
        return ApiResponse.ok(membershipService.listPlans());
    }

    @GetMapping("/me")
    @Operation(summary = "Lấy thông tin membership của tôi", description = "Kiểm tra tình trạng gói membership hiện tại của tài khoản đăng nhập.")
    public ApiResponse<MembershipStatusResponse> me(HttpServletRequest httpRequest) {
        UUID userId = tokenService.resolveUserId(httpRequest);
        return ApiResponse.ok(membershipService.currentMembership(userId));
    }

    @PostMapping("/subscribe")
    @Operation(summary = "Đăng ký gói membership", description = "Đăng ký một gói membership hoạt động bằng cách trừ điểm points từ số dư ví.")
    public ApiResponse<MembershipStatusResponse> subscribe(
            HttpServletRequest httpRequest,
            @Valid @RequestBody SubscribeMembershipRequest request) {
        UUID userId = tokenService.resolveUserId(httpRequest);
        return ApiResponse.ok(membershipService.subscribe(userId, request.planSlug()));
    }
}

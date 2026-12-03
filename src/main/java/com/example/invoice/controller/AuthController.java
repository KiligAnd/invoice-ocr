package com.example.invoice.controller;

import com.example.invoice.common.Result;
import com.example.invoice.security.CurrentUser;
import com.example.invoice.service.AuthService;
import lombok.Data;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口：发码/登录/注册/登出/平台登录 当前用户信息
 * 全部为公开或仅依赖JWT 无租户参数（租户一律取自令牌）
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @Data
    public static class CodeRequest {
        private String email;
    }

    @Data
    public static class LoginRequest {
        private String email;
        private String code;
    }

    @Data
    public static class PlatformLoginRequest {
        private String email;
        private String code;
        private String password;
    }

    @Data
    public static class RegisterRequest {
        private String type;
        private String email;
        private String companyName;
    }

    /** 发送登录验证码（防枚举：无论是否注册统一文案） */
    @PostMapping("/code")
    public Result<Void> sendCode(@RequestBody CodeRequest req) {
        authService.sendCode(req.getEmail());
        return Result.success(null);
    }

    /** 验证码登录 */
    @PostMapping("/login")
    public Result<AuthService.LoginResult> login(@RequestBody LoginRequest req) {
        return Result.success(authService.login(req.getEmail(), req.getCode()));
    }

    /** 注册：type=PERSONAL/ENTERPRISE 企业需companyName */
    @PostMapping("/register")
    public Result<AuthService.RegisterResult> register(@RequestBody RegisterRequest req) {
        return Result.success(authService.register(req.getType(), req.getEmail(), req.getCompanyName()));
    }

    /** 平台管理员登录：验证码+兜底密码双因子 */
    @PostMapping("/platform/login")
    public Result<AuthService.LoginResult> platformLogin(@RequestBody PlatformLoginRequest req) {
        return Result.success(authService.platformLogin(req.getEmail(), req.getCode(), req.getPassword()));
    }

    /** 登出：全端令牌作废 */
    @PostMapping("/logout")
    public Result<Void> logout(@AuthenticationPrincipal CurrentUser user) {
        authService.logout(user.userId(), user.tenantId());
        return Result.success(null);
    }

    /** 当前登录用户信息（前端会话恢复/调试用） */
    @GetMapping("/me")
    public Result<CurrentUser> me(@AuthenticationPrincipal CurrentUser user) {
        return Result.success(user);
    }
}

package com.tsuk1.itsmygo.controller.auth;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ratelimit.RateLimit;
import com.tsuk1.itsmygo.pojo.dto.auth.LoginRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.LoginResponse;
import com.tsuk1.itsmygo.pojo.vo.rbac.PermissionView;
import com.tsuk1.itsmygo.pojo.dto.auth.RegisterRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsCodeRequest;
import com.tsuk1.itsmygo.pojo.vo.auth.SmsCodeView;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsLoginRequest;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.service.auth.AuthService;
import com.tsuk1.itsmygo.service.rbac.RbacService;
import com.tsuk1.itsmygo.common.constants.RoleConstants;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final RbacService rbacService;

    public AuthController(AuthService authService, RbacService rbacService) {
        this.authService = authService;
        this.rbacService = rbacService;
    }

    /** 按 IP 限流：防批量注册 */
    @RateLimit(scene = "register", limit = 5, windowSeconds = 60, byIp = true)
    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody RegisterRequest request) {
        return Result.ok(authService.register(request));
    }

    /** 按 IP 限流：防密码暴力破解（匿名接口，没有 userId 可用） */
    @RateLimit(scene = "login", limit = 10, windowSeconds = 60, byIp = true)
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    /** 发送短信验证码（演示模式：响应直接回显验证码，前端顶部通知展示） */
    @RateLimit(scene = "sms-code", limit = 5, windowSeconds = 60, byIp = true)
    @PostMapping("/sms-code")
    public Result<SmsCodeView> sendSmsCode(@Valid @RequestBody SmsCodeRequest request) {
        return Result.ok(authService.sendSmsCode(request));
    }

    /** 手机号 + 验证码登录；手机号未注册时自动创建顾客 */
    @RateLimit(scene = "sms-login", limit = 10, windowSeconds = 60, byIp = true)
    @PostMapping("/sms-login")
    public Result<LoginResponse> smsLogin(@Valid @RequestBody SmsLoginRequest request) {
        return Result.ok(authService.smsLogin(request));
    }

    /** 需要认证：回显 token 解析出的身份，用于前端校验登录态 */
    @GetMapping("/me")
    public Result<CurrentUser> me(@AuthenticationPrincipal CurrentUser currentUser) {
        return Result.ok(currentUser);
    }

    /** 当前管理员的子角色与权限码；非管理员返回空列表（前端只用于菜单/按钮显隐，后端仍会校验） */
    @GetMapping("/permissions")
    public Result<PermissionView> permissions(@AuthenticationPrincipal CurrentUser currentUser) {
        if (currentUser == null || !RoleConstants.ADMIN.equals(currentUser.role())) {
            return Result.ok(new PermissionView(java.util.List.of(), java.util.List.of()));
        }
        return Result.ok(new PermissionView(
                rbacService.roleCodes(currentUser.id()),
                rbacService.permissionCodes(currentUser.id()).stream().sorted().toList()));
    }
}

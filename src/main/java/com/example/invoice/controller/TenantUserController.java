package com.example.invoice.controller;

import com.example.invoice.common.BizException;
import com.example.invoice.common.Result;
import com.example.invoice.dao.TenantDao;
import com.example.invoice.dao.UserDao;
import com.example.invoice.security.CurrentUser;
import com.example.invoice.service.AuditService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 租户成员最小管理：企业ADMIN查看成员/添加普通用户（无密码 登录走邮箱验证码）
 * 完整成员管理（停用/移除/邀请链接）在切片3
 */
@RestController
@RequestMapping("/api/tenant/users")
@RequiredArgsConstructor
public class TenantUserController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$");

    private final UserDao userDao;
    private final TenantDao tenantDao;
    private final AuditService auditService;

    @Data
    public static class CreateUserRequest {
        private String email;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public Result<List<UserDao.UserBrief>> list(@AuthenticationPrincipal CurrentUser user) {
        return Result.success(userDao.listByTenant(user.tenantId()));
    }

    /** 添加普通用户（仅企业租户） */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping
    public Result<Long> create(@AuthenticationPrincipal CurrentUser user, @RequestBody CreateUserRequest req) {
        String type = tenantDao.findById(user.tenantId())
                .map(TenantDao.TenantRow::type).orElse(null);
        if (!"ENTERPRISE".equals(type)) {
            throw new BizException("仅企业租户支持成员管理（个人租户即你本人）");
        }
        if (req.getEmail() == null) {
            throw new BizException("邮箱不能为空");
        }
        String email = req.getEmail().trim().toLowerCase();
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new BizException("邮箱格式不合法");
        }
        if (userDao.findByEmail(email).isPresent()) {
            throw new BizException("该邮箱已是注册用户");
        }
        long id = userDao.insert(user.tenantId(), email, null, "USER");
        auditService.log(user.tenantId(), user.userId(), "USER_CREATE", email, "企业ADMIN添加普通用户");
        return Result.success(id);
    }
}

package com.example.invoice.security;

/**
 * 认证后的当前用户上下文（JWT过滤器装载 控制器经@AuthenticationPrincipal获取）
 * tenantId为null=平台管理员 提示词发布权等策略判定统一走本类方法
 */
public record CurrentUser(Long userId, Long tenantId, String role, String email) {

    public boolean isPlatform() {
        return "PLATFORM".equals(role);
    }

    /** 提示词直发权：平台管理员 或 企业ADMIN（个人租户ADMIN无直发权 走平台审批） */
    public boolean canPublishPrompt(String tenantType) {
        return isPlatform() || ("ENTERPRISE".equals(tenantType) && "ADMIN".equals(role));
    }
}

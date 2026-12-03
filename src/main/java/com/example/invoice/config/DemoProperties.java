package com.example.invoice.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 免登录演示账号配置 前缀 ocr.demo
 * 仅在 ocr.security.enabled=false（本地演示）时生效：
 * 保存凭证没有登录态可用 统一归属到这个固定租户/用户
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ocr.demo")
public class DemoProperties {

    /** 演示租户ID */
    private long tenantId = 990001L;

    /** 演示用户ID */
    private long userId = 990001L;

    /** 演示租户名称 不存在时用于自动创建 */
    private String tenantName = "演示租户";

    /** 演示租户编码 */
    private String tenantCode = "DEMO";

    /** 演示用户邮箱 不存在时用于自动创建 */
    private String userEmail = "demo@local";

    /** 演示用户角色 */
    private String userRole = "USER";
}

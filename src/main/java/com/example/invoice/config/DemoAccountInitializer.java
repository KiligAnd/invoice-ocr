package com.example.invoice.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 免登录演示账号初始化（仅 ocr.security.enabled=false 时装配）
 *
 * 背景：安全开关关闭时没有登录态 保存凭证需要 TENANT_ID/USER_ID（表上NOT NULL且有外键）
 * 做法：启动时幂等确保演示租户/用户存在 保存时统一归属到它们
 * 不影响真实数据：只在不存在时创建 已存在则跳过
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(0)
@ConditionalOnProperty(prefix = "ocr.security", name = "enabled", havingValue = "false")
public class DemoAccountInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbc;
    private final DemoProperties demoProperties;

    @Override
    public void run(String... args) {
        try {
            ensureTenant();
            ensureUser();
        } catch (Exception e) {
            // 初始化失败不阻塞启动 保存时会因外键失败给出明确提示
            log.warn("[演示] 演示账号初始化失败 保存凭证可能报外键错误: {}", e.getMessage());
        }
    }

    /** 演示租户不存在则创建 */
    private void ensureTenant() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM OCR_TENANT WHERE TENANT_ID = ?",
                Integer.class, demoProperties.getTenantId());
        if (count != null && count > 0) {
            log.info("[演示] 演示租户已存在 tenantId={}", demoProperties.getTenantId());
            return;
        }
        jdbc.update("INSERT INTO OCR_TENANT (TENANT_ID, TENANT_TYPE, TENANT_NAME, TENANT_CODE) VALUES (?, ?, ?, ?)",
                demoProperties.getTenantId(), "ENTERPRISE",
                demoProperties.getTenantName(), demoProperties.getTenantCode());
        log.info("[演示] 已创建演示租户 tenantId={} code={}",
                demoProperties.getTenantId(), demoProperties.getTenantCode());
    }

    /** 演示用户不存在则创建 */
    private void ensureUser() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM OCR_USER WHERE USER_ID = ?",
                Integer.class, demoProperties.getUserId());
        if (count != null && count > 0) {
            log.info("[演示] 演示用户已存在 userId={}", demoProperties.getUserId());
            return;
        }
        jdbc.update("INSERT INTO OCR_USER (USER_ID, TENANT_ID, EMAIL, ROLE) VALUES (?, ?, ?, ?)",
                demoProperties.getUserId(), demoProperties.getTenantId(),
                demoProperties.getUserEmail(), demoProperties.getUserRole());
        log.info("[演示] 已创建演示用户 userId={} tenantId={}",
                demoProperties.getUserId(), demoProperties.getTenantId());
    }
}

package com.example.invoice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 审计日志（OCR_AUDIT_LOG） 任何失败仅告警不影响主流程
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final JdbcTemplate jdbc;

    public void log(Long tenantId, Long userId, String action, String resourceType, String detail) {
        try {
            long id = jdbc.queryForObject("SELECT OCR_SEQ_AUDIT_LOG.NEXTVAL FROM DUAL", Long.class);
            jdbc.update("INSERT INTO OCR_AUDIT_LOG (ID, TENANT_ID, USER_ID, ACTION, RESOURCE_TYPE, DETAIL) "
                    + "VALUES (?, ?, ?, ?, ?, ?)", id, tenantId, userId, action, resourceType, detail);
        } catch (Exception e) {
            log.warn("审计写入失败 action={} detail={}: {}", action, detail, e.getMessage());
        }
    }
}

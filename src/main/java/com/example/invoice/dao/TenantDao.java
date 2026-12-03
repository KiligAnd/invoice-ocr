package com.example.invoice.dao;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 租户表访问（OCR_TENANT）
 */
@Repository
@RequiredArgsConstructor
public class TenantDao {

    private final JdbcTemplate jdbc;

    public record TenantRow(Long id, String type, String name, String code, String status) {
    }

    public long insert(String type, String name) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_TENANT.NEXTVAL FROM DUAL", Long.class);
        // 展示短码：T+6位零填充 简洁且天然唯一
        jdbc.update("INSERT INTO OCR_TENANT (TENANT_ID, TENANT_TYPE, TENANT_NAME, TENANT_CODE) VALUES (?, ?, ?, ?)",
                id, type, name, "T" + String.format("%06d", id));
        return id;
    }

    public Optional<TenantRow> findById(long tenantId) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT TENANT_ID, TENANT_TYPE, TENANT_NAME, TENANT_CODE, STATUS FROM OCR_TENANT WHERE TENANT_ID = ?",
                tenantId);
        return rs.next() ? Optional.of(map(rs)) : Optional.empty();
    }

    public Optional<TenantRow> findByName(String name) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT TENANT_ID, TENANT_TYPE, TENANT_NAME, TENANT_CODE, STATUS FROM OCR_TENANT WHERE TENANT_NAME = ?",
                name);
        return rs.next() ? Optional.of(map(rs)) : Optional.empty();
    }

    private TenantRow map(SqlRowSet rs) {
        return new TenantRow(rs.getLong("TENANT_ID"), rs.getString("TENANT_TYPE"),
                rs.getString("TENANT_NAME"), rs.getString("TENANT_CODE"), rs.getString("STATUS"));
    }
}

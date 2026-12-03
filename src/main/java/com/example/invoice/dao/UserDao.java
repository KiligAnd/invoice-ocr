package com.example.invoice.dao;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 用户表访问（OCR_USER） 全部走显式SQL 租户隔离边界清晰可审计
 */
@Repository
@RequiredArgsConstructor
public class UserDao {

    private final JdbcTemplate jdbc;

    public record UserRow(Long id, Long tenantId, String email, String passwordHash,
                          String role, String status, long tokenVersion) {
    }

    public Optional<UserRow> findByEmail(String email) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT USER_ID, TENANT_ID, EMAIL, PASSWORD_HASH, ROLE, STATUS, TOKEN_VERSION FROM OCR_USER WHERE EMAIL = ?",
                email);
        return rs.next() ? Optional.of(map(rs)) : Optional.empty();
    }

    public Optional<UserRow> findById(long userId) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT USER_ID, TENANT_ID, EMAIL, PASSWORD_HASH, ROLE, STATUS, TOKEN_VERSION FROM OCR_USER WHERE USER_ID = ?",
                userId);
        return rs.next() ? Optional.of(map(rs)) : Optional.empty();
    }

    /** 新建用户 ID取自OCR_SEQ_USER */
    public long insert(Long tenantId, String email, String passwordHash, String role) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_USER.NEXTVAL FROM DUAL", Long.class);
        jdbc.update("INSERT INTO OCR_USER (USER_ID, TENANT_ID, EMAIL, PASSWORD_HASH, ROLE) VALUES (?, ?, ?, ?, ?)",
                id, tenantId, email, passwordHash, role);
        return id;
    }

    public void updateLastLogin(long userId) {
        jdbc.update("UPDATE OCR_USER SET LAST_LOGIN_AT = SYSTIMESTAMP WHERE USER_ID = ?", userId);
    }

    /** 登出作废：tokenVersion+1 使该用户所有旧JWT失效 */
    public void bumpTokenVersion(long userId) {
        jdbc.update("UPDATE OCR_USER SET TOKEN_VERSION = TOKEN_VERSION + 1 WHERE USER_ID = ?", userId);
    }

    /** 租户成员轻量行 */
    public record UserBrief(long id, String email, String role, String status) {
    }

    /** 本租户全部成员（成员管理用） */
    public java.util.List<UserBrief> listByTenant(long tenantId) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT USER_ID, EMAIL, ROLE, STATUS FROM OCR_USER WHERE TENANT_ID = ? ORDER BY USER_ID", tenantId);
        java.util.List<UserBrief> list = new java.util.ArrayList<>();
        while (rs.next()) {
            list.add(new UserBrief(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
        }
        return list;
    }

    private UserRow map(SqlRowSet rs) {
        Long tenantId = rs.getLong("TENANT_ID");
        if (rs.wasNull()) {
            tenantId = null;
        }
        return new UserRow(rs.getLong("USER_ID"), tenantId, rs.getString("EMAIL"),
                rs.getString("PASSWORD_HASH"), rs.getString("ROLE"), rs.getString("STATUS"),
                rs.getLong("TOKEN_VERSION"));
    }
}

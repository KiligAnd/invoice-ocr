package com.example.invoice.dao;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 登录验证码访问（OCR_LOGIN_CODE） 存SHA-256哈希 明码不落库
 */
@Repository
@RequiredArgsConstructor
public class LoginCodeDao {

    private final JdbcTemplate jdbc;

    public record CodeRow(long id, String codeHash, int attempts) {
    }

    /** 冷却期内是否已发过码 */
    public boolean existsRecent(String email, int cooldownSeconds) {
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM OCR_LOGIN_CODE WHERE EMAIL = ? AND CREATED_AT > SYSTIMESTAMP - ? / 86400",
                Integer.class, email, cooldownSeconds);
        return cnt != null && cnt > 0;
    }

    /** 当日已发码数 */
    public int countToday(String email) {
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM OCR_LOGIN_CODE WHERE EMAIL = ? AND CREATED_AT > TRUNC(SYSDATE)",
                Integer.class, email);
        return cnt == null ? 0 : cnt;
    }

    public void insert(String email, String codeHash, LocalDateTime expiresAt) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_LOGIN_CODE.NEXTVAL FROM DUAL", Long.class);
        jdbc.update("INSERT INTO OCR_LOGIN_CODE (ID, EMAIL, CODE_HASH, EXPIRES_AT) VALUES (?, ?, ?, ?)",
                id, email, codeHash, Timestamp.valueOf(expiresAt));
    }

    /** 取该邮箱最近一条未使用且未过期的验证码（过期判断下推SQL 避免Oracle时间戳类型转换坑） */
    public Optional<CodeRow> latestUnused(String email) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT ID, CODE_HASH, ATTEMPTS FROM OCR_LOGIN_CODE "
                        + "WHERE EMAIL = ? AND USED = 'N' AND EXPIRES_AT > SYSTIMESTAMP "
                        + "ORDER BY ID DESC FETCH FIRST 1 ROWS ONLY", email);
        return rs.next() ? Optional.of(new CodeRow(rs.getLong("ID"), rs.getString("CODE_HASH"), rs.getInt("ATTEMPTS")))
                : Optional.empty();
    }

    public void markUsed(long id) {
        jdbc.update("UPDATE OCR_LOGIN_CODE SET USED = 'Y' WHERE ID = ?", id);
    }

    public void incAttempts(long id) {
        jdbc.update("UPDATE OCR_LOGIN_CODE SET ATTEMPTS = ATTEMPTS + 1 WHERE ID = ?", id);
    }

    /** 清理一天前的验证码行 */
    public void cleanOld() {
        jdbc.update("DELETE FROM OCR_LOGIN_CODE WHERE CREATED_AT < SYSTIMESTAMP - 1");
    }
}

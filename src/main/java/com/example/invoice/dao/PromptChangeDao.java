package com.example.invoice.dao;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 提示词变更单访问（OCR_PROMPT_CHANGE）
 * 审批权硬校验在Service层：企业单=同租户ADMIN 个人单=PLATFORM
 * CLOB列（PROPOSED_FRAGMENT）一律活ResultSet读取
 */
@Repository
@RequiredArgsConstructor
public class PromptChangeDao {

    private final JdbcTemplate jdbc;

    public record ChangeRow(long id, long tenantId, String country, long baseVersionId,
                            String proposedFragment, String reason, String badCase,
                            String sourceType, long requesterId, String status) {
    }

    /** 列表轻量行（不含CLOB 供审批箱/我的提交列表） */
    public record ChangeBrief(long id, String country, String sourceType, String status,
                              String reason, String requesterEmail, String versionScope) {
    }

    public long insert(long tenantId, String country, long baseVersionId, String proposedFragment,
                       String reason, String badCase, String sourceType, long requesterId) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_PROMPT_CHANGE.NEXTVAL FROM DUAL", Long.class);
        jdbc.update("INSERT INTO OCR_PROMPT_CHANGE "
                        + "(ID, TENANT_ID, COUNTRY_CODE, BASE_VERSION_ID, PROPOSED_FRAGMENT, REASON, BAD_CASE, SOURCE_TYPE, REQUESTER_ID) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, country, baseVersionId, proposedFragment, reason, badCase, sourceType, requesterId);
        return id;
    }

    /** 详情（含CLOB）活ResultSet RowMapper读取 */
    public Optional<ChangeRow> findById(long id) {
        List<ChangeRow> list = jdbc.query(
                "SELECT ID, TENANT_ID, COUNTRY_CODE, BASE_VERSION_ID, PROPOSED_FRAGMENT, REASON, BAD_CASE, "
                        + "SOURCE_TYPE, REQUESTER_ID, STATUS FROM OCR_PROMPT_CHANGE WHERE ID = ?",
                (rs, rowNum) -> new ChangeRow(rs.getLong("ID"), rs.getLong("TENANT_ID"),
                        rs.getString("COUNTRY_CODE"), rs.getLong("BASE_VERSION_ID"),
                        rs.getString("PROPOSED_FRAGMENT"), rs.getString("REASON"), rs.getString("BAD_CASE"),
                        rs.getString("SOURCE_TYPE"), rs.getLong("REQUESTER_ID"), rs.getString("STATUS")),
                id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** 本租户变更单列表（status为null查全部） */
    public List<ChangeBrief> listByTenant(long tenantId, String status) {
        StringBuilder sql = new StringBuilder(
                "SELECT C.ID, C.COUNTRY_CODE, C.SOURCE_TYPE, C.STATUS, C.REASON, U.EMAIL, C.BAD_CASE "
                        + "FROM OCR_PROMPT_CHANGE C JOIN OCR_USER U ON C.REQUESTER_ID = U.USER_ID "
                        + "WHERE C.TENANT_ID = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        if (status != null && !status.isBlank()) {
            sql.append(" AND C.STATUS = ?");
            params.add(status);
        }
        sql.append(" ORDER BY C.ID DESC");
        return queryBrief(sql.toString(), params.toArray());
    }

    /** 平台审批箱：个人用户的变更单（P2扩展CONTRIBUTE贡献单） */
    public List<ChangeBrief> listForPlatform(String status) {
        StringBuilder sql = new StringBuilder(
                "SELECT C.ID, C.COUNTRY_CODE, C.SOURCE_TYPE, C.STATUS, C.REASON, U.EMAIL, C.BAD_CASE "
                        + "FROM OCR_PROMPT_CHANGE C JOIN OCR_USER U ON C.REQUESTER_ID = U.USER_ID "
                        + "WHERE C.SOURCE_TYPE = 'PERSONAL'");
        List<Object> params = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            sql.append(" AND C.STATUS = ?");
            params.add(status);
        }
        sql.append(" ORDER BY C.ID DESC");
        return queryBrief(sql.toString(), params.toArray());
    }

    /** 审批通过（条件更新防重复处理） */
    public boolean markApproved(long id, long reviewerId, String applyTo, String comment) {
        return jdbc.update("UPDATE OCR_PROMPT_CHANGE SET STATUS = 'APPROVED', REVIEWER_ID = ?, APPLY_TO = ?, "
                        + "REVIEW_COMMENT = ?, REVIEWED_AT = SYSTIMESTAMP WHERE ID = ? AND STATUS = 'PENDING'",
                reviewerId, applyTo, comment, id) > 0;
    }

    /** 驳回（条件更新防重复处理） */
    public boolean markRejected(long id, long reviewerId, String comment) {
        return jdbc.update("UPDATE OCR_PROMPT_CHANGE SET STATUS = 'REJECTED', REVIEWER_ID = ?, "
                        + "REVIEW_COMMENT = ?, REVIEWED_AT = SYSTIMESTAMP WHERE ID = ? AND STATUS = 'PENDING'",
                reviewerId, comment, id) > 0;
    }

    private List<ChangeBrief> queryBrief(String sql, Object... params) {
        SqlRowSet rs = jdbc.queryForRowSet(sql, params);
        List<ChangeBrief> list = new ArrayList<>();
        while (rs.next()) {
            list.add(new ChangeBrief(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), rs.getString(7)));
        }
        return list;
    }
}

package com.example.invoice.dao;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 提示词版本与生效指针访问（OCR_PROMPT_VERSION / OCR_COUNTRY_PROMPT）
 * 约定：TENANT_ID=0为官方基线指针行；版本表TENANT_ID为NULL=基线版本
 */
@Repository
@RequiredArgsConstructor
public class PromptDao {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public record VersionRow(long id, Long tenantId, String country, String versionNo,
                             String fragment, String vatRatesJson, String source) {
    }

    public record CountryRow(String country, String versionNo) {
    }

    public long insertVersion(Long tenantId, String country, String versionNo, String fragment,
                              String vatRatesJson, String changelog, long createdBy, String source) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_PROMPT_VERSION.NEXTVAL FROM DUAL", Long.class);
        jdbc.update("INSERT INTO OCR_PROMPT_VERSION "
                        + "(ID, TENANT_ID, COUNTRY_CODE, VERSION_NO, FRAGMENT, VAT_RATES, CHANGELOG, CREATED_BY, SOURCE) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, country, versionNo, fragment, vatRatesJson, changelog, createdBy, source);
        return id;
    }

    /** 生效指针写入（存在则更新） */
    public void upsertPointer(long tenantId, String country, long versionId) {
        int updated = jdbc.update(
                "UPDATE OCR_COUNTRY_PROMPT SET CURRENT_VERSION_ID = ?, UPDATED_AT = SYSTIMESTAMP "
                        + "WHERE TENANT_ID = ? AND COUNTRY_CODE = ?", versionId, tenantId, country);
        if (updated == 0) {
            jdbc.update("INSERT INTO OCR_COUNTRY_PROMPT (TENANT_ID, COUNTRY_CODE, CURRENT_VERSION_ID) VALUES (?, ?, ?)",
                    tenantId, country, versionId);
        }
    }

    public Optional<Long> findPointerVersionId(long tenantId, String country) {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT CURRENT_VERSION_ID FROM OCR_COUNTRY_PROMPT WHERE TENANT_ID = ? AND COUNTRY_CODE = ?",
                tenantId, country);
        return rs.next() ? Optional.of(rs.getLong("CURRENT_VERSION_ID")) : Optional.empty();
    }

    /** 按ID取版本 CLOB列必须用活ResultSet读取（CachedRowSet的getString会返回SerialClob对象串） */
    public Optional<VersionRow> findVersionById(long id) {
        List<VersionRow> list = jdbc.query(
                "SELECT ID, TENANT_ID, COUNTRY_CODE, VERSION_NO, FRAGMENT, VAT_RATES, SOURCE "
                        + "FROM OCR_PROMPT_VERSION WHERE ID = ?",
                (rs, rowNum) -> {
                    Long tenantId = rs.getLong("TENANT_ID");
                    if (rs.wasNull()) {
                        tenantId = null;
                    }
                    return new VersionRow(rs.getLong("ID"), tenantId, rs.getString("COUNTRY_CODE"),
                            rs.getString("VERSION_NO"), rs.getString("FRAGMENT"), rs.getString("VAT_RATES"),
                            rs.getString("SOURCE"));
                }, id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** 基线国家清单（tenant=0指针） */
    public List<CountryRow> baselineCountries() {
        SqlRowSet rs = jdbc.queryForRowSet(
                "SELECT P.COUNTRY_CODE, V.VERSION_NO FROM OCR_COUNTRY_PROMPT P "
                        + "JOIN OCR_PROMPT_VERSION V ON P.CURRENT_VERSION_ID = V.ID "
                        + "WHERE P.TENANT_ID = 0 ORDER BY P.COUNTRY_CODE");
        List<CountryRow> list = new ArrayList<>();
        while (rs.next()) {
            list.add(new CountryRow(rs.getString(1), rs.getString(2)));
        }
        return list;
    }

    /** 自动版本号发布：{country}-v{ID} 严格递增免查询计数 */
    public long insertVersionAuto(Long tenantId, String country, String fragment,
                                  String vatRatesJson, String changelog, long createdBy, String source) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_PROMPT_VERSION.NEXTVAL FROM DUAL", Long.class);
        jdbc.update("INSERT INTO OCR_PROMPT_VERSION "
                        + "(ID, TENANT_ID, COUNTRY_CODE, VERSION_NO, FRAGMENT, VAT_RATES, CHANGELOG, CREATED_BY, SOURCE) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, country, country + "-v" + id, fragment, vatRatesJson, changelog, createdBy, source);
        return id;
    }

    /** 删除租户覆写指针（回归基线） */
    public void deletePointer(long tenantId, String country) {
        jdbc.update("DELETE FROM OCR_COUNTRY_PROMPT WHERE TENANT_ID = ? AND COUNTRY_CODE = ?", tenantId, country);
    }

    /** 版本历史轻量行（不含CLOB 按ID倒序） tenantId=null查官方基线历史 */
    public record VersionBrief(long id, String versionNo, String changelog, String source) {
    }

    public List<VersionBrief> versions(Long tenantId, String country) {
        SqlRowSet rs = tenantId == null
                ? jdbc.queryForRowSet("SELECT ID, VERSION_NO, CHANGELOG, SOURCE FROM OCR_PROMPT_VERSION "
                        + "WHERE TENANT_ID IS NULL AND COUNTRY_CODE = ? ORDER BY ID DESC", country)
                : jdbc.queryForRowSet("SELECT ID, VERSION_NO, CHANGELOG, SOURCE FROM OCR_PROMPT_VERSION "
                        + "WHERE TENANT_ID = ? AND COUNTRY_CODE = ? ORDER BY ID DESC", tenantId, country);
        List<VersionBrief> list = new ArrayList<>();
        while (rs.next()) {
            list.add(new VersionBrief(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
        }
        return list;
    }

    /** vatRates JSON -> double[] 解析失败返回null（不勾稽） */
    public double[] parseVatRates(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, double[].class);
        } catch (Exception e) {
            return null;
        }
    }

    /** vatRates数组 -> JSON存储 */
    public String toVatRatesJson(double[] rates) {
        if (rates == null || rates.length == 0) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(rates);
        } catch (Exception e) {
            return "[]";
        }
    }
}

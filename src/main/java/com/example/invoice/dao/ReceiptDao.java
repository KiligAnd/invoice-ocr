package com.example.invoice.dao;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * 凭证表 OCR_RECEIPT 访问
 * 读：RAG 查重粗筛、增量同步拉取
 * 写：前端确认核算后保存凭证（insert）、向量化完成回写 EMBEDDED
 * EMBEDDED 列由 RagSchemaInitializer 幂等追加 RAG开启时才会查询此列
 */
@Repository
@RequiredArgsConstructor
public class ReceiptDao {

    // 查重所需字段统一列表 避免各处SQL不一致
    private static final String COLUMNS =
            "ID, TENANT_ID, COUNTRY, MERCHANT_NAME, RECEIPT_NUM, RECEIPT_DATE, INVOICE_NO, TOTAL_PRICE, DESCRIPTION";

    private final JdbcTemplate jdbc;

    /**
     * 凭证关键字段行 构造指纹+查重粗筛共用
     * receiptNum=票据号/流水号 invoiceNo=发票号
     */
    public record ReceiptRow(long id, Long tenantId, String country, String merchantName,
                             String receiptNum, String receiptDate, String invoiceNo,
                             Double totalPrice, String description) {
    }

    /** 增量同步：拉取未向量化的凭证 分页 limit 条 */
    public List<ReceiptRow> findPendingEmbedded(int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT WHERE EMBEDDED = 0 ORDER BY ID FETCH FIRST ? ROWS ONLY",
                (rs, rowNum) -> mapRow(rs), limit);
    }

    /** 按ID取凭证关键字段 单条同步用 */
    public Optional<ReceiptRow> findById(long id) {
        List<ReceiptRow> list = jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT WHERE ID = ?",
                (rs, rowNum) -> mapRow(rs), id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** 规则1：按发票号精确查重（同租户 排除自身） */
    public List<ReceiptRow> findByInvoiceNo(long tenantId, long excludeReceiptId, String invoiceNo) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT "
                        + "WHERE TENANT_ID = ? AND ID <> ? AND INVOICE_NO = ? ORDER BY ID",
                (rs, rowNum) -> mapRow(rs),
                tenantId, excludeReceiptId, invoiceNo);
    }

    /** 规则2.1：按商家+流水号精确查重（同租户 排除自身） */
    public List<ReceiptRow> findByReceiptNum(long tenantId, long excludeReceiptId,
                                             String merchantName, String receiptNum) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT "
                        + "WHERE TENANT_ID = ? AND ID <> ? AND MERCHANT_NAME = ? AND RECEIPT_NUM = ? ORDER BY ID",
                (rs, rowNum) -> mapRow(rs),
                tenantId, excludeReceiptId, merchantName, receiptNum);
    }

    /** 规则2：无发票号时先判断是否同商家 无同商家凭证则不可能重复直接返回false */
    public boolean existsSameMerchant(long tenantId, long excludeReceiptId, String merchantName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM OCR_RECEIPT WHERE TENANT_ID = ? AND ID <> ? AND MERCHANT_NAME = ?",
                Integer.class, tenantId, excludeReceiptId, merchantName);
        return count != null && count > 0;
    }

    /**
     * 规则2.2：同商家范围内粗筛 金额容差内 + 日期窗口内
     * RECEIPT_DATE 为 VARCHAR2(yyyy-MM-dd) 字典序即时间序 直接BETWEEN比较
     */
    public List<ReceiptRow> findCandidatesByMerchant(long tenantId, long excludeReceiptId, String merchantName,
                                                     double amount, double tolerance,
                                                     String dateFrom, String dateTo) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT "
                        + "WHERE TENANT_ID = ? AND ID <> ? AND MERCHANT_NAME = ? "
                        + "AND ABS(TOTAL_PRICE - ?) <= ? AND RECEIPT_DATE BETWEEN ? AND ? ORDER BY ID",
                (rs, rowNum) -> mapRow(rs),
                tenantId, excludeReceiptId, merchantName, amount, tolerance, dateFrom, dateTo);
    }

    /** 无商家名时的退化路径：同租户全量粗筛（金额容差 + 日期窗口） */
    public List<ReceiptRow> findDuplicateCandidates(long tenantId, long excludeReceiptId,
                                                    double amount, double tolerance,
                                                    String dateFrom, String dateTo) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT "
                        + "WHERE TENANT_ID = ? AND ID <> ? "
                        + "AND ABS(TOTAL_PRICE - ?) <= ? AND RECEIPT_DATE BETWEEN ? AND ? ORDER BY ID",
                (rs, rowNum) -> mapRow(rs),
                tenantId, excludeReceiptId, amount, tolerance, dateFrom, dateTo);
    }

    /**
     * 通道B粗筛：金额完全相同 + 日期完全相同
     * 故意不加商户名条件 因为同一张票的商户名可能被OCR抽成品牌名或门店地址
     * 金额和日期同时精确匹配已是很强的重复信号 明细相似度在向量层再卡
     */
    public List<ReceiptRow> findCandidatesByExactAmountDate(long tenantId, long excludeReceiptId,
                                                            double amount, String receiptDate) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM OCR_RECEIPT "
                        + "WHERE TENANT_ID = ? AND ID <> ? "
                        + "AND ABS(TOTAL_PRICE - ?) < 0.01 AND RECEIPT_DATE = ? ORDER BY ID",
                (rs, rowNum) -> mapRow(rs),
                tenantId, excludeReceiptId, amount, receiptDate);
    }

    /** 标记凭证已向量化 增量同步成功后回写 */
    public void markEmbedded(long receiptId) {
        jdbc.update("UPDATE OCR_RECEIPT SET EMBEDDED = 1 WHERE ID = ?", receiptId);
    }

    /**
     * 生成当日业务票据号 RC-yyyyMMdd-NNN 供前端展示与人工追溯
     * 取同租户当日同前缀的最大序号+1；并发冲突由 租户+票据号 唯一约束兜底
     * 前缀 "RC-yyyyMMdd-" 固定12字符 故序号从第13位截取
     */
    public String nextReceiptNum(long tenantId, String datePart) {
        String prefix = "RC-" + datePart + "-";
        Integer maxSeq = jdbc.queryForObject(
                "SELECT MAX(TO_NUMBER(SUBSTR(RECEIPT_NUM, 13))) FROM OCR_RECEIPT "
                        + "WHERE TENANT_ID = ? AND REGEXP_LIKE(RECEIPT_NUM, '^RC-[0-9]{8}-[0-9]+$') "
                        + "AND RECEIPT_NUM LIKE ?",
                Integer.class, tenantId, prefix + "%");
        int next = (maxSeq == null ? 0 : maxSeq) + 1;
        return prefix + String.format("%03d", next);
    }

    /**
     * 保存凭证 返回新生成的凭证ID
     * ID 取自 OCR_SEQ_RECEIPT 序列 与项目其他表保持一致的取号方式
     */
    public long insert(long tenantId, long userId, String receiptNum, String country, String expenseType,
                       String receiptDate, String description, double totalPrice, String merchantName,
                       String invoiceNo, Double taxAmount, Double totalQuantity, String detailsJson,
                       String confidenceLevel, String warningsJson, String imageUrl,
                       int dupFlag, String dupRemark) {
        long id = jdbc.queryForObject("SELECT OCR_SEQ_RECEIPT.NEXTVAL FROM DUAL", Long.class);
        jdbc.update("INSERT INTO OCR_RECEIPT (ID, TENANT_ID, USER_ID, RECEIPT_NUM, COUNTRY, EXPENSE_TYPE, "
                        + "RECEIPT_DATE, DESCRIPTION, TOTAL_PRICE, MERCHANT_NAME, INVOICE_NO, TAX_AMOUNT, "
                        + "TOTAL_QUANTITY, DETAILS, CONFIDENCE_LEVEL, WARNINGS, IMAGE_URL, DUP_FLAG, DUP_REMARK) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, userId, receiptNum, country, expenseType, receiptDate, description,
                totalPrice, merchantName, invoiceNo, taxAmount, totalQuantity, detailsJson,
                confidenceLevel, warningsJson, imageUrl, dupFlag, dupRemark);
        return id;
    }

    private ReceiptRow mapRow(ResultSet rs) throws SQLException {
        Long tenantId = rs.getLong("TENANT_ID");
        if (rs.wasNull()) {
            tenantId = null;
        }
        Double totalPrice = rs.getDouble("TOTAL_PRICE");
        if (rs.wasNull()) {
            totalPrice = null;
        }
        return new ReceiptRow(
                rs.getLong("ID"),
                tenantId,
                rs.getString("COUNTRY"),
                rs.getString("MERCHANT_NAME"),
                rs.getString("RECEIPT_NUM"),
                rs.getString("RECEIPT_DATE"),
                rs.getString("INVOICE_NO"),
                totalPrice,
                rs.getString("DESCRIPTION"));
    }
}

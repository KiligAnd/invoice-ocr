package com.example.invoice.dao;

import com.example.invoice.util.VectorSimilarity;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.io.ByteArrayInputStream;
import java.sql.Blob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 凭证向量存取 OCR_RECEIPT_VECTOR
 * 向量以 float[] 定长序列化存 BLOB（维度2048 约8KB）小数据量直接字节读写
 * 与 OCR_RECEIPT 一对一 receipt_id 即主键
 */
@Repository
@RequiredArgsConstructor
public class ReceiptVectorDao {

    private final JdbcTemplate jdbc;

    /** 向量行 receipt_id + 向量 */
    public record VectorRow(long receiptId, float[] vector) {
    }

    /**
     * 保存向量（幂等 upsert：存在则更新 不存在则插入）
     * 同时存两份向量：EMBEDDING=完整指纹(含商户名) EMBEDDING_NM=不含商户名的指纹
     * 双通道查重各用一份 商户名不稳定时有兜底
     * BLOB 用 setBinaryStream 写入：向量约8KB 超过Oracle setBytes的4000字节上限
     */
    public void save(long receiptId, long tenantId, float[] vector, float[] vectorNoMerchant,
                     String fingerprint) {
        byte[] bytes = VectorSimilarity.toBytes(vector);
        byte[] bytesNm = (vectorNoMerchant == null || vectorNoMerchant.length == 0)
                ? null : VectorSimilarity.toBytes(vectorNoMerchant);
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM OCR_RECEIPT_VECTOR WHERE RECEIPT_ID = ?", Integer.class, receiptId);
        if (exists != null && exists > 0) {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "UPDATE OCR_RECEIPT_VECTOR SET EMBEDDING = ?, EMBEDDING_NM = ?, FINGERPRINT = ?, "
                                + "UPDATED_AT = SYSTIMESTAMP WHERE RECEIPT_ID = ?");
                ps.setBinaryStream(1, new ByteArrayInputStream(bytes), bytes.length);
                setNullableBlob(ps, 2, bytesNm);
                ps.setString(3, fingerprint);
                ps.setLong(4, receiptId);
                return ps;
            });
        } else {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO OCR_RECEIPT_VECTOR (RECEIPT_ID, TENANT_ID, EMBEDDING, EMBEDDING_NM, "
                                + "FINGERPRINT) VALUES (?, ?, ?, ?, ?)");
                ps.setLong(1, receiptId);
                ps.setLong(2, tenantId);
                ps.setBinaryStream(3, new ByteArrayInputStream(bytes), bytes.length);
                setNullableBlob(ps, 4, bytesNm);
                ps.setString(5, fingerprint);
                return ps;
            });
        }
    }

    /** BLOB 参数写入 空值显式 setNull 避免驱动类型推断失败 */
    private void setNullableBlob(PreparedStatement ps, int index, byte[] bytes) throws SQLException {
        if (bytes == null) {
            ps.setNull(index, java.sql.Types.BLOB);
            return;
        }
        ps.setBinaryStream(index, new ByteArrayInputStream(bytes), bytes.length);
    }

    /**
     * 按 receiptId 批量取向量 查重精排用 只拉粗筛候选集 不全表扫描
     * 返回 receiptId -> 向量 的映射
     */
    public Map<Long, float[]> findVectorsByIds(List<Long> receiptIds) {
        if (receiptIds == null || receiptIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", receiptIds.stream().map(x -> "?").toList());
        String sql = "SELECT RECEIPT_ID, EMBEDDING FROM OCR_RECEIPT_VECTOR WHERE RECEIPT_ID IN (" + placeholders + ")";
        List<VectorRow> rows = jdbc.query(sql, (rs, rowNum) -> mapVectorRow(rs), receiptIds.toArray());
        Map<Long, float[]> map = new HashMap<>();
        for (VectorRow row : rows) {
            map.put(row.receiptId(), row.vector());
        }
        return map;
    }

    /**
     * 按 receiptId 批量取"不含商户名"的向量 通道B精排用
     * EMBEDDING_NM 为空的历史数据直接跳过（下次重建向量后补上）
     */
    public Map<Long, float[]> findNoMerchantVectorsByIds(List<Long> receiptIds) {
        if (receiptIds == null || receiptIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", receiptIds.stream().map(x -> "?").toList());
        String sql = "SELECT RECEIPT_ID, EMBEDDING_NM FROM OCR_RECEIPT_VECTOR WHERE RECEIPT_ID IN ("
                + placeholders + ") AND EMBEDDING_NM IS NOT NULL";
        List<VectorRow> rows = jdbc.query(sql, (rs, rowNum) -> {
            Blob blob = rs.getBlob("EMBEDDING_NM");
            byte[] bytes = (blob == null || blob.length() == 0)
                    ? null : blob.getBytes(1, (int) blob.length());
            return new VectorRow(rs.getLong("RECEIPT_ID"), VectorSimilarity.toFloats(bytes));
        }, receiptIds.toArray());
        Map<Long, float[]> map = new HashMap<>();
        for (VectorRow row : rows) {
            if (row.vector() != null && row.vector().length > 0) {
                map.put(row.receiptId(), row.vector());
            }
        }
        return map;
    }

    /** 删除向量（凭证作废/删除时调用 保持双写一致） */
    public void deleteByReceiptId(long receiptId) {
        jdbc.update("DELETE FROM OCR_RECEIPT_VECTOR WHERE RECEIPT_ID = ?", receiptId);
    }

    private VectorRow mapVectorRow(ResultSet rs) throws SQLException {
        byte[] bytes = null;
        Blob blob = rs.getBlob("EMBEDDING");
        if (blob != null && blob.length() > 0) {
            bytes = blob.getBytes(1, (int) blob.length());
        }
        return new VectorRow(rs.getLong("RECEIPT_ID"), VectorSimilarity.toFloats(bytes));
    }
}

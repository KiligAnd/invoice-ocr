package com.example.invoice.model.vo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * 查重命中的疑似重复凭证 返给前端展示 由用户确认是否真的重复
 * 字段统一 snake_case 与 InvoiceExtractVO 保持一致 否则前端按 snake_case 取值会全部取不到
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record DuplicateCandidate(
        long receiptId,
        // 业务票据号 如 RC-20261127-001 前端弹窗展示用
        String receiptNum,
        String merchantName,
        String receiptDate,
        String invoiceNo,
        Double totalPrice,
        double similarity,
        // 判定依据：发票号相同 / 流水号相同 / 内容相似 便于前端展示命中原因
        String matchReason
) {
}

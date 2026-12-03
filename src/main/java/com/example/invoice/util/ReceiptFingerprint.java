package com.example.invoice.util;

import com.example.invoice.model.vo.InvoiceExtractVO;

import java.util.List;

/**
 * 凭证查重指纹文本构造（纯函数 无状态）
 * 把凭证关键字段拼接成一段语义文本 用于向量化
 * 同一张票两次OCR可能有细微差异 但整体语义指纹高度相似 → 向量相似度高
 * 不同的票关键字段不同 → 向量差异明显
 */
public final class ReceiptFingerprint {

    private ReceiptFingerprint() {
    }

    /**
     * 构造查重指纹文本
     * 字段顺序与权重：商户/日期/发票号/金额 是判重核心 描述作为补充语义
     */
    public static String build(String country, String merchantName, String receiptDate,
                               String invoiceNo, Double totalPrice, String description) {
        StringBuilder sb = new StringBuilder();
        sb.append("国家=").append(safe(country));
        sb.append(" 商户=").append(safe(merchantName));
        sb.append(" 日期=").append(safe(receiptDate));
        sb.append(" 发票号=").append(safe(invoiceNo));
        sb.append(" 金额=").append(totalPrice == null ? "" : String.format("%.2f", totalPrice));
        sb.append(" 描述=").append(safe(description));
        return sb.toString();
    }

    /**
     * 构造不含商户名的指纹（通道B用）
     * 同一张票的商户名可能被OCR抽成品牌名或门店地址（如 KFC JAGONYA AYAM / KFC THAMRIN LIPPO CIKARANG）
     * 商户名进入指纹会把相似度显著拉低（实测从0.99掉到0.87）
     * 故此通道只用 金额+日期+发票号+明细 判定 由调用方先用金额和日期做精确粗筛
     */
    public static String buildWithoutMerchant(String country, String receiptDate,
                                              String invoiceNo, Double totalPrice, String description) {
        StringBuilder sb = new StringBuilder();
        sb.append("国家=").append(safe(country));
        sb.append(" 日期=").append(safe(receiptDate));
        sb.append(" 发票号=").append(safe(invoiceNo));
        sb.append(" 金额=").append(totalPrice == null ? "" : String.format("%.2f", totalPrice));
        sb.append(" 描述=").append(safe(description));
        return sb.toString();
    }

    /**
     * 由明细项拼接描述文本 名称x数量 分号分隔
     * 识别阶段与保存阶段必须用同一份拼接结果 否则同一张票两侧指纹不一致
     * 实测：入库用前端概括描述、识别用完整明细时 相似度从0.99掉到0.86 导致查重失效
     * 税费/外带费/抹零等非商品行不参与语义 否则会稀释商品信息的权重
     * 无有效明细时返回 null 由调用方兜底
     */
    public static String buildItemsDescription(List<InvoiceExtractVO.ItemEntry> items) {
        if (items == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (InvoiceExtractVO.ItemEntry item : items) {
            if (item == null || item.getName() == null || item.getName().isBlank()) {
                continue;
            }
            String name = item.getName().trim();
            if (isNonItemLine(name)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(";");
            }
            sb.append(name);
            if (item.getQuantity() != null) {
                sb.append("x").append(item.getQuantity());
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 判断是否为税费/外带费/抹零这类非商品行 */
    private static boolean isNonItemLine(String name) {
        String lower = name.toLowerCase();
        if (lower.contains("tax") || lower.contains("fee") || lower.contains("rounding")) {
            return true;
        }
        return name.contains("税") || name.contains("抹零") || name.contains("外带费");
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}

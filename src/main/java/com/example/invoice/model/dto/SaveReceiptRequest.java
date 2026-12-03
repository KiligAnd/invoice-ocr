package com.example.invoice.model.dto;

import com.example.invoice.model.vo.InvoiceExtractVO;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.List;

/**
 * 凭证保存请求（前端"确认核算"后提交）
 * 字段与 OCR_RECEIPT 表对齐 统一 snake_case
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class SaveReceiptRequest {
    // 流水号/票据号 为空时后端自动生成（表有唯一约束不能为空）
    private String receiptNum;
    // 国家 ISO 3166-1 两位字母 必填
    private String country;
    // 费用类型 LODGING/MEAL/TRANSPORT/MATERIAL 必填
    private String expenseType;
    // 票面日期 yyyy-MM-dd
    private String receiptDate;
    // 商户名称
    private String merchantName;
    // 发票号 有值则查重优先按发票号精确判定
    private String invoiceNo;
    // 总金额 必填
    private Double totalPrice;
    // 税额
    private Double taxAmount;
    // 总数量
    private Double totalQuantity;
    // 明细文本描述 为空时由 items 自动拼接
    private String description;
    // 结构化明细 存入 DETAILS(JSON)
    private List<InvoiceExtractVO.ItemEntry> items;
    // 模型自评清晰度 high/medium/low
    private String confidenceLevel;
    // 校验警告 存入 WARNINGS(JSON)
    private List<String> warnings;
    // 票据图片地址
    private String imageUrl;
    // 用户已确认"仍要报销" 命中疑似重复时只有为 true 才允许入库
    // 前端流程：首次提交 → 返回 need_confirm + 疑似列表（不入库）→ 用户确认后带此标记重新提交
    private Boolean confirmDuplicate;
}

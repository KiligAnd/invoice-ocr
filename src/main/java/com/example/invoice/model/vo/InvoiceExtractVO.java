package com.example.invoice.model.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.List;

/**
 * 票据核心信息提取结果 扁平schema与提示词约定一致 统一snake_case
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class InvoiceExtractVO {
    // 费用类型 服务端强制回传传入值
    private String feeType;
    // 币种 后端由传入值或国家推导 模型不识别
    private String currency;
    // 模型自评清晰度三档 high/medium/low
    private String confidenceLevel;
    // 代码侧校验与勾稽修正警告
    private List<String> warnings;
    // 票据列表 多页PDF按页顺序 单张长度为1
    private List<InvoiceItem> invoices;
    // 耗时观测 毫秒
    private TimingInfo timingInfo;
    // RAG重复报销查重命中列表 空=无疑似 仅开启rag.duplicate-check时填充 未开启/无命中为null不序列化
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<DuplicateCandidate> duplicateCandidates;

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class TimingInfo {
        // 大模型调用耗时
        private Long modelMs;
        // 后端处理总耗时 含上传
        private Long totalMs;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class InvoiceItem {
        // 商户名称 非必选
        private String merchantName;
        // 票面日期 yyyy-MM-dd 非必选
        private String date;
        // 计税区读数 供代码勾稽校验 读不到则null
        private TaxInfo taxInfo;
        // 消费明细 必选
        private List<ItemEntry> items;
        // 总价 必选 勾稽锁定后可能被代码修正
        private Double totalAmount;
        // TR超市感知层：模型逐物理行照抄输出 仅供代码绑定引擎消费 WRITE_ONLY不外泄
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        private List<RawRow> rawRows;
    }

    /** 感知层物理行 绑定由代码侧确定性规则引擎完成 模型禁止自行判断归属 */
    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class RawRow {
        // 行原文
        private String text;
        // 行类型 product商品名行/price_line计价行/other其他（抬头/小计/KDV/找零等）
        private String type;
        // 计价行数量
        private Double qty;
        // 计价行单位 KG或AD
        private String unit;
        // 计价行单价
        private Double unitPrice;
        // 行级KDV税率（%20→20） 给税率数字合法安放处 防串入qty
        private Double taxRate;
        // 商品行右端总价
        private Double amount;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class TaxInfo {
        // 税额 原样读数
        private Double vatAmount;
        // 不含税净额 原样读数
        private Double netAmount;
        // 免税/零税率销售额 原样读数 票面无则null
        private Double exemptAmount;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class ItemEntry {
        // 商品/物料标准名称 无法辨认输出「手写连笔无法逐字辨识」或null
        private String name;
        // 数量
        private Double quantity;
        // 单位
        private String unit;
        // 单价
        private Double unitPrice;
        // 该行小计金额 倒挤修正后可能被代码覆盖
        private Double amount;
        // 行级置信度0-100 数学锁定/印刷=95 清晰手写=85 需推断=60 模糊=30
        private Integer confidence;
    }
}

package com.example.invoice.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 凭证查重配置 前缀 rag.duplicate-check
 * 总开关 enabled=false 时 其余RAG组件(@ConditionalOnProperty)不装配 主链路零影响
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.duplicate-check")
public class RagProperties {

    /** 总开关 */
    private boolean enabled;

    /** SQL粗筛金额容差(元) 同一张票两次OCR读数可能有微小差异 */
    private double amountTolerance = 1.0;

    /** SQL粗筛日期窗口(天) 候选凭证日期在前后N天内 */
    private int dateWindowDays = 3;

    /** 通道A阈值：完整指纹(含商户名)相似度 高于此值判为疑似重复 需用真实数据标定 */
    private double similarityThreshold = 0.92;

    /** 通道B阈值：金额完全相同且日期相同 且 不含商户名的指纹相似度 高于此值判疑似
     *  兜底场景：同一张票被OCR抽成不同商户名（品牌名 vs 门店地址）时通道A会漏判 */
    private double channelBThreshold = 0.95;

    /** 返回疑似重复的最大条数 */
    private int topK = 5;

    /** 启动增量同步每批向量化条数 避免内存溢出或接口限流 */
    private int syncBatchSize = 100;
}

package com.example.invoice.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * RAG 表结构幂等初始化（仅 rag.duplicate-check.enabled=true 时注册）
 * 不依赖 ocr.p0-ddl 开关 开启RAG即自动确保：
 *   1. OCR_RECEIPT 存在 EMBEDDED 列（向量化同步标记）
 *   2. OCR_RECEIPT_VECTOR 表及租户索引存在
 * 所有 DDL 先查 user_* 视图判存在性 已存在则跳过 重复启动无害
 * 执行顺序 @Order(1) 先于增量同步(@Order(2)) 确保同步时表已就绪
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(1)
@ConditionalOnProperty(prefix = "rag.duplicate-check", name = "enabled", havingValue = "true")
public class RagSchemaInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbc;

    @Override
    public void run(String... args) {
        ensureEmbeddedColumn();
        ensureVectorTable();
        ensureNoMerchantColumn();
        ensureDupFlagColumns();
        log.info("[RAG] 表结构初始化完成");
    }

    /** OCR_RECEIPT 追加 EMBEDDED 列（0=未向量化 1=已向量化） 存在则跳过 */
    private void ensureEmbeddedColumn() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_tab_columns WHERE table_name = 'OCR_RECEIPT' AND column_name = 'EMBEDDED'",
                Integer.class);
        if (count != null && count > 0) {
            log.info("[RAG] OCR_RECEIPT.EMBEDDED 列已存在 跳过");
            return;
        }
        jdbc.execute("ALTER TABLE OCR_RECEIPT ADD (EMBEDDED NUMBER(1) DEFAULT 0)");
        log.info("[RAG] 已为 OCR_RECEIPT 追加 EMBEDDED 列");
    }

    /** 创建凭证向量表及租户索引 存在则跳过 */
    private void ensureVectorTable() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_tables WHERE table_name = 'OCR_RECEIPT_VECTOR'",
                Integer.class);
        if (count != null && count > 0) {
            log.info("[RAG] OCR_RECEIPT_VECTOR 表已存在 跳过");
            return;
        }
        jdbc.execute("CREATE TABLE OCR_RECEIPT_VECTOR ("
                + "RECEIPT_ID NUMBER(19) NOT NULL, "
                + "TENANT_ID NUMBER(19) NOT NULL, "
                + "EMBEDDING BLOB NOT NULL, "
                + "FINGERPRINT CLOB, "
                + "CREATED_AT TIMESTAMP(0) DEFAULT SYSTIMESTAMP NOT NULL, "
                + "UPDATED_AT TIMESTAMP(0) DEFAULT SYSTIMESTAMP NOT NULL, "
                + "CONSTRAINT PK_OCR_RECEIPT_VECTOR PRIMARY KEY (RECEIPT_ID), "
                + "CONSTRAINT FK_OCR_RV_RECEIPT FOREIGN KEY (RECEIPT_ID) REFERENCES OCR_RECEIPT (ID))");
        jdbc.execute("CREATE INDEX IDX_OCR_RV_TENANT ON OCR_RECEIPT_VECTOR (TENANT_ID)");
        log.info("[RAG] 已创建 OCR_RECEIPT_VECTOR 表及租户索引");
    }

    /** OCR_RECEIPT_VECTOR 追加 EMBEDDING_NM 列（不含商户名的指纹向量 通道B用） 存在则跳过 */
    private void ensureNoMerchantColumn() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_tab_columns WHERE table_name = 'OCR_RECEIPT_VECTOR' "
                        + "AND column_name = 'EMBEDDING_NM'", Integer.class);
        if (count != null && count > 0) {
            log.info("[RAG] OCR_RECEIPT_VECTOR.EMBEDDING_NM 列已存在 跳过");
            return;
        }
        // 允许为空：历史凭证重建前该列无值 查重时按"该候选无通道B向量"跳过
        jdbc.execute("ALTER TABLE OCR_RECEIPT_VECTOR ADD (EMBEDDING_NM BLOB)");
        log.info("[RAG] 已为 OCR_RECEIPT_VECTOR 追加 EMBEDDING_NM 列");
    }

    /**
     * OCR_RECEIPT 追加疑似重复标识列
     * DUP_FLAG 0=正常 1=用户确认后仍入库的疑似重复票据
     * DUP_REMARK 记录命中的历史票据与相似度 便于单据列表展示与审计追溯
     */
    private void ensureDupFlagColumns() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_tab_columns WHERE table_name = 'OCR_RECEIPT' AND column_name = 'DUP_FLAG'",
                Integer.class);
        if (count != null && count > 0) {
            log.info("[RAG] OCR_RECEIPT.DUP_FLAG 列已存在 跳过");
            return;
        }
        jdbc.execute("ALTER TABLE OCR_RECEIPT ADD (DUP_FLAG NUMBER(1) DEFAULT 0)");
        jdbc.execute("ALTER TABLE OCR_RECEIPT ADD (DUP_REMARK VARCHAR2(500))");
        log.info("[RAG] 已为 OCR_RECEIPT 追加 DUP_FLAG / DUP_REMARK 列");
    }
}

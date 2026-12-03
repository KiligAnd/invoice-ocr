package com.example.invoice.service;

import com.example.invoice.config.RagProperties;
import com.example.invoice.dao.ReceiptDao;
import com.example.invoice.dao.ReceiptVectorDao;
import com.example.invoice.util.ReceiptFingerprint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 凭证向量增量同步服务（仅 rag.duplicate-check.enabled=true 时装配）
 *
 * 职责：
 * 1. 启动后异步把历史未向量化的凭证(EMBEDDED=0)批量向量化入库 不阻塞启动
 * 2. 提供 syncOne 供新凭证保存后触发单条向量化
 *
 * 幂等：存向量用 upsert + markEmbedded 回写 重复执行不会重复写入
 * 容错：单条失败不影响同批其他；连续多批失败停止避免死循环 下次重启重试
 * 顺序：@Order(2) 晚于 @Order(1) 的 RagSchemaInitializer 确保同步时表已就绪
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Order(2)
@ConditionalOnProperty(prefix = "rag.duplicate-check", name = "enabled", havingValue = "true")
public class ReceiptVectorSyncService implements CommandLineRunner {

    private final ReceiptDao receiptDao;
    private final ReceiptVectorDao receiptVectorDao;
    private final EmbeddingService embeddingService;
    private final RagProperties ragProperties;
    private final TaskExecutor taskExecutor;

    @Override
    public void run(String... args) {
        // 异步执行历史数据同步 不阻塞应用启动
        taskExecutor.execute(() -> {
            try {
                syncIncremental();
            } catch (Exception e) {
                log.error("[RAG] 启动增量同步异常", e);
            }
        });
    }

    /** 增量同步：循环拉取 EMBEDDED=0 的凭证 直到全部处理完或连续失败 */
    public void syncIncremental() {
        int batchSize = ragProperties.getSyncBatchSize();
        int total = 0;
        int failStreak = 0;
        while (true) {
            List<ReceiptDao.ReceiptRow> rows = receiptDao.findPendingEmbedded(batchSize);
            if (rows.isEmpty()) {
                break;
            }
            int done = syncBatch(rows);
            total += done;
            if (done == 0) {
                failStreak++;
                // 连续2批全部失败 停止避免死循环 待排查后重启重试
                if (failStreak >= 2) {
                    log.warn("[RAG] 连续多批向量化失败 停止增量同步 请排查后重启重试");
                    break;
                }
            } else {
                failStreak = 0;
            }
            // 不足一页说明已到末尾
            if (rows.size() < batchSize) {
                break;
            }
        }
        log.info("[RAG] 增量同步结束 本次处理{}条", total);
    }

    /** 单条同步：新凭证保存后调用 同步执行（调用方决定是否异步包裹） */
    public void syncOne(long receiptId) {
        receiptDao.findById(receiptId).ifPresent(row -> syncBatch(List.of(row)));
    }

    /** 处理一批：构造双指纹 → 批量向量化 → 存双向量+标记 单条失败不影响同批 */
    private int syncBatch(List<ReceiptDao.ReceiptRow> rows) {
        // 1. 构造每条凭证的两份指纹：含商户名（通道A）和不含商户名（通道B）
        List<String> fingerprints = new ArrayList<>();
        List<String> fingerprintsNoMerchant = new ArrayList<>();
        for (ReceiptDao.ReceiptRow row : rows) {
            fingerprints.add(ReceiptFingerprint.build(
                    row.country(), row.merchantName(), row.receiptDate(),
                    row.invoiceNo(), row.totalPrice(), row.description()));
            fingerprintsNoMerchant.add(ReceiptFingerprint.buildWithoutMerchant(
                    row.country(), row.receiptDate(),
                    row.invoiceNo(), row.totalPrice(), row.description()));
        }
        // 2. 两份指纹分别批量向量化 任一失败整批跳过（下次重试）
        List<float[]> vectors;
        List<float[]> vectorsNoMerchant;
        try {
            vectors = embeddingService.embedBatch(fingerprints);
            vectorsNoMerchant = embeddingService.embedBatch(fingerprintsNoMerchant);
        } catch (Exception e) {
            log.warn("[RAG] 批量向量化失败 size={} err={}", rows.size(), e.getMessage());
            return 0;
        }
        // 3. 逐条存双向量并标记 EMBEDDED=1
        int ok = 0;
        for (int i = 0; i < rows.size(); i++) {
            ReceiptDao.ReceiptRow row = rows.get(i);
            float[] vector = i < vectors.size() ? vectors.get(i) : new float[0];
            if (vector.length == 0) {
                continue;  // 主向量化失败 不标记 下次重试
            }
            float[] vectorNoMerchant = i < vectorsNoMerchant.size()
                    ? vectorsNoMerchant.get(i) : new float[0];
            try {
                long tenantId = row.tenantId() == null ? 0L : row.tenantId();
                receiptVectorDao.save(row.id(), tenantId, vector, vectorNoMerchant, fingerprints.get(i));
                receiptDao.markEmbedded(row.id());
                ok++;
            } catch (Exception e) {
                log.warn("[RAG] 存向量失败 receiptId={} err={}", row.id(), e.getMessage());
            }
        }
        return ok;
    }
}

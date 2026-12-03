package com.example.invoice.service;

import com.example.invoice.config.RagProperties;
import com.example.invoice.dao.ReceiptDao;
import com.example.invoice.dao.ReceiptVectorDao;
import com.example.invoice.model.vo.DuplicateCandidate;
import com.example.invoice.util.ReceiptFingerprint;
import com.example.invoice.util.VectorSimilarity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 重复报销查重服务（仅 rag.duplicate-check.enabled=true 时装配）
 *
 * 分层判定规则：
 *   规则1：有发票号 → 用发票号精确判重（同租户）
 *   规则2.1：无发票号 + 同商家 + 有流水号 → 用流水号精确判重
 *   通道A：无发票号无流水号 且存在同商家历史凭证 → 同商家范围内
 *          用完整指纹(含商户名)算余弦相似度 ≥ similarity-threshold 判疑似
 *   通道B：金额完全相同 + 日期相同 → 用不含商户名的指纹算余弦相似度
 *          ≥ channel-b-threshold 判疑似
 *          用途：同一张票的商户名可能被OCR抽成品牌名或门店地址（实测相似度从0.99掉到0.76）
 *                通道A会完全漏判 故用金额日期精确定位 + 明细语义做兜底
 *   两条通道结果合并去重 同一凭证优先保留通道A
 *
 * 精确判定（发票号/流水号）相似度记为1.0；向量判定给真实相似度
 * 多租户：所有SQL强制 tenant_id 不会跨租户召回
 * 降级：缺关键字段或向量化失败 返回空列表 不阻塞主识别流程
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "rag.duplicate-check", name = "enabled", havingValue = "true")
public class DuplicateCheckService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final ReceiptDao receiptDao;
    private final ReceiptVectorDao receiptVectorDao;
    private final EmbeddingService embeddingService;
    private final RagProperties ragProperties;

    /**
     * 查重 返回疑似重复的历史凭证列表 空列表=无疑似
     *
     * @param tenantId         当前租户ID（隔离红线 必须传）
     * @param excludeReceiptId 排除的凭证ID 新凭证未入库传0 已保存凭证重查传自身ID
     * @param invoiceNo        发票号 有则优先按发票号判重
     * @param receiptNum       流水号/票据号 无发票号且同商家时用于判重
     */
    public List<DuplicateCandidate> check(Long tenantId, long excludeReceiptId, String country,
                                          String merchantName, String receiptDate, String invoiceNo,
                                          String receiptNum, Double totalPrice, String description) {
        // 租户是隔离红线 缺了无法安全查重 直接返回空
        if (tenantId == null) {
            return List.of();
        }
        boolean hasMerchant = notBlank(merchantName);

        // 规则1：有发票号 直接按发票号精确判重
        if (notBlank(invoiceNo)) {
            List<ReceiptDao.ReceiptRow> hits = receiptDao.findByInvoiceNo(
                    tenantId, excludeReceiptId, invoiceNo.trim());
            return toExactCandidates(hits, "发票号相同");
        }
        // 规则2.1：同商家且有流水号 按流水号精确判重
        if (hasMerchant && notBlank(receiptNum)) {
            List<ReceiptDao.ReceiptRow> hits = receiptDao.findByReceiptNum(
                    tenantId, excludeReceiptId, merchantName.trim(), receiptNum.trim());
            return toExactCandidates(hits, "流水号相同");
        }
        // 向量判定需要金额和日期 缺任一都无法可靠查重
        if (totalPrice == null || receiptDate == null || receiptDate.isBlank()) {
            return List.of();
        }

        // 通道A：同商家范围内 用完整指纹(含商户名)算相似度
        List<DuplicateCandidate> channelA = new ArrayList<>();
        if (hasMerchant && receiptDao.existsSameMerchant(tenantId, excludeReceiptId, merchantName.trim())) {
            channelA = channelACheck(tenantId, excludeReceiptId, country, merchantName,
                    receiptDate, invoiceNo, totalPrice, description);
        }
        // 通道B：金额完全相同且日期相同 用不含商户名的指纹算相似度
        // 兜底场景：同一张票被OCR抽成品牌名或门店地址两个不同商户名 通道A会完全漏判
        List<DuplicateCandidate> channelB = channelBCheck(tenantId, excludeReceiptId, country,
                receiptDate, invoiceNo, totalPrice, description);

        return mergeByReceiptId(channelA, channelB);
    }

    /** 通道A：同商家候选集 + 完整指纹(含商户名)相似度 阈值 similarityThreshold */
    private List<DuplicateCandidate> channelACheck(Long tenantId, long excludeReceiptId, String country,
                                                   String merchantName, String receiptDate, String invoiceNo,
                                                   Double totalPrice, String description) {
        // 金额容差 + 日期窗口 粗筛候选 避免全表拉向量
        String dateFrom = dateShift(receiptDate, -ragProperties.getDateWindowDays());
        String dateTo = dateShift(receiptDate, ragProperties.getDateWindowDays());
        if (dateFrom == null || dateTo == null) {
            return List.of();  // 日期格式异常 无法粗筛
        }
        List<ReceiptDao.ReceiptRow> candidates = receiptDao.findCandidatesByMerchant(
                tenantId, excludeReceiptId, merchantName.trim(),
                totalPrice, ragProperties.getAmountTolerance(), dateFrom, dateTo);
        if (candidates.isEmpty()) {
            return List.of();
        }
        // 指纹字段顺序必须与入库时一致 否则相似度失真
        String fingerprint = ReceiptFingerprint.build(country, merchantName, receiptDate,
                invoiceNo, totalPrice, description);
        float[] queryVector = embeddingService.embed(fingerprint);
        if (queryVector.length == 0) {
            log.info("[RAG] 通道A跳过：向量化失败 date={} amount={}", receiptDate, totalPrice);
            return List.of();
        }
        Map<Long, float[]> vectorMap = receiptVectorDao.findVectorsByIds(toIds(candidates));
        return scoreCandidates(queryVector, candidates, vectorMap,
                ragProperties.getSimilarityThreshold(), "内容相似");
    }

    /** 通道B：金额完全相同+日期相同的候选 + 不含商户名指纹相似度 阈值 channelBThreshold */
    private List<DuplicateCandidate> channelBCheck(Long tenantId, long excludeReceiptId, String country,
                                                   String receiptDate, String invoiceNo,
                                                   Double totalPrice, String description) {
        // 金额和日期都精确匹配 是很强的重复信号 不依赖易波动的商户名
        List<ReceiptDao.ReceiptRow> candidates = receiptDao.findCandidatesByExactAmountDate(
                tenantId, excludeReceiptId, totalPrice, receiptDate);
        if (candidates.isEmpty()) {
            return List.of();
        }
        String fingerprint = ReceiptFingerprint.buildWithoutMerchant(
                country, receiptDate, invoiceNo, totalPrice, description);
        float[] queryVector = embeddingService.embed(fingerprint);
        if (queryVector.length == 0) {
            log.info("[RAG] 通道B跳过：向量化失败 date={} amount={}", receiptDate, totalPrice);
            return List.of();
        }
        Map<Long, float[]> vectorMap = receiptVectorDao.findNoMerchantVectorsByIds(toIds(candidates));
        return scoreCandidates(queryVector, candidates, vectorMap,
                ragProperties.getChannelBThreshold(), "金额日期明细高度相似(商户名不一致)");
    }

    /** 逐条算余弦相似度 过滤阈值 返回命中的候选 */
    private List<DuplicateCandidate> scoreCandidates(float[] queryVector, List<ReceiptDao.ReceiptRow> candidates,
                                                     Map<Long, float[]> vectorMap,
                                                     double threshold, String reason) {
        List<DuplicateCandidate> result = new ArrayList<>();
        for (ReceiptDao.ReceiptRow c : candidates) {
            float[] candidateVector = vectorMap.get(c.id());
            if (candidateVector == null || candidateVector.length == 0) {
                continue;  // 该候选尚未向量化 跳过
            }
            double similarity = VectorSimilarity.cosine(queryVector, candidateVector);
            if (similarity >= threshold) {
            result.add(new DuplicateCandidate(c.id(), c.receiptNum(), c.merchantName(), c.receiptDate(),
                        c.invoiceNo(), c.totalPrice(), similarity, reason));
            }
        }
        return result;
    }

    /** 合并双通道结果：同一凭证保留通道A（命中原因更精确） 按相似度降序取TopK */
    private List<DuplicateCandidate> mergeByReceiptId(List<DuplicateCandidate> channelA,
                                                      List<DuplicateCandidate> channelB) {
        Map<Long, DuplicateCandidate> merged = new LinkedHashMap<>();
        for (DuplicateCandidate c : channelA) {
            merged.put(c.receiptId(), c);
        }
        for (DuplicateCandidate c : channelB) {
            merged.putIfAbsent(c.receiptId(), c);
        }
        List<DuplicateCandidate> result = new ArrayList<>(merged.values());
        result.sort((a, b) -> Double.compare(b.similarity(), a.similarity()));
        if (result.size() > ragProperties.getTopK()) {
            return new ArrayList<>(result.subList(0, ragProperties.getTopK()));
        }
        return result;
    }

    /** 候选行转ID列表 供批量取向量 */
    private List<Long> toIds(List<ReceiptDao.ReceiptRow> rows) {
        List<Long> ids = new ArrayList<>();
        for (ReceiptDao.ReceiptRow row : rows) {
            ids.add(row.id());
        }
        return ids;
    }

    /** 精确判定（发票号/流水号）命中 相似度记1.0 命中原因由reason标注 */
    private List<DuplicateCandidate> toExactCandidates(List<ReceiptDao.ReceiptRow> rows, String reason) {
        List<DuplicateCandidate> result = new ArrayList<>();
        for (ReceiptDao.ReceiptRow row : rows) {
            result.add(new DuplicateCandidate(row.id(), row.receiptNum(), row.merchantName(), row.receiptDate(),
                    row.invoiceNo(), row.totalPrice(), 1.0, reason));
        }
        return result;
    }

    /** 字符串非空（去空格后）判断 */
    private boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** 日期字符串加减天数 返回yyyy-MM-dd 解析失败返回null */
    private String dateShift(String dateStr, int days) {
        try {
            LocalDate date = LocalDate.parse(dateStr, DATE_FMT);
            return date.plusDays(days).format(DATE_FMT);
        } catch (Exception e) {
            return null;
        }
    }
}

package com.example.invoice.service;

import com.example.invoice.common.BizException;
import com.example.invoice.config.DemoProperties;
import com.example.invoice.dao.ReceiptDao;
import com.example.invoice.model.dto.SaveReceiptRequest;
import com.example.invoice.model.vo.DuplicateCandidate;
import com.example.invoice.model.vo.InvoiceExtractVO;
import com.example.invoice.util.ReceiptFingerprint;
import com.example.invoice.model.vo.SaveReceiptResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 凭证保存服务（前端"确认核算"后调用）
 *
 * 流程：校验 → 落库 OCR_RECEIPT → 异步触发向量化 → 同步查重返回结果
 * RAG 关闭时：向量化/查重两个 Bean 不存在 通过 ObjectProvider 判空跳过 保存功能照常可用
 * 不阻塞：向量化异步执行 保存和查重不受影响
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReceiptSaveService {

    // DESCRIPTION 列定义 VARCHAR2(500) 超长会写库失败 需截断
    private static final int DESCRIPTION_MAX_LEN = 500;

    private final ReceiptDao receiptDao;
    // 免登录演示模式下 凭证归属的固定租户/用户
    private final DemoProperties demoProperties;
    // RAG 组件仅在 rag.duplicate-check.enabled=true 时装配 故用 ObjectProvider 延迟判空
    private final ObjectProvider<ReceiptVectorSyncService> vectorSyncProvider;
    private final ObjectProvider<DuplicateCheckService> duplicateCheckProvider;
    private final TaskExecutor taskExecutor;
    private final ObjectMapper objectMapper;

    // 鉴权开关：关闭时（本地演示）无登录态 回落演示租户；开启时必须有登录态
    @Value("${ocr.security.enabled:true}")
    private boolean securityEnabled;

    /**
     * 保存凭证
     *
     * @return 凭证ID + 疑似重复列表（RAG关闭或无疑似时为空）
     */
    public SaveReceiptResult save(Long tenantId, Long userId, SaveReceiptRequest req) {
        // 1. 确定归属租户/用户：有登录态用登录态；鉴权关闭（本地演示）时回落到演示账号
        long ownerTenantId;
        long ownerUserId;
        if (tenantId != null && userId != null) {
            ownerTenantId = tenantId;
            ownerUserId = userId;
        } else if (!securityEnabled) {
            ownerTenantId = demoProperties.getTenantId();
            ownerUserId = demoProperties.getUserId();
            log.info("[保存] 免登录演示模式 凭证归属演示租户 tenantId={}", ownerTenantId);
        } else {
            // 鉴权已开启却没有登录态 拒绝保存
            throw new BizException("登录信息缺失 无法保存凭证 请先登录");
        }
        if (isBlank(req.getCountry())) {
            throw new BizException("国家不能为空");
        }
        if (isBlank(req.getExpenseType())) {
            throw new BizException("费用类型不能为空");
        }
        if (req.getTotalPrice() == null) {
            throw new BizException("总金额不能为空");
        }

        // 2. 票面流水号：只有前端传的才参与判重
        // 后端自动生成的编号受唯一约束保证唯一 拿它判重会让内容相似度这一层永远走不到
        String checkReceiptNum = isBlank(req.getReceiptNum()) ? null : req.getReceiptNum().trim();

        // 3. 明细文本（列有长度限制需截断）与识别阶段共用同一套拼接保证查重指纹一致
        String description = buildDescription(req);

        // 4. 先查重 未确认不落库
        // 命中疑似重复且用户未点"仍确认核算"时 直接返回疑似列表 库里不产生任何记录
        DuplicateCheckService checker = duplicateCheckProvider.getIfAvailable();
        List<DuplicateCandidate> duplicates = List.of();
        if (checker != null) {
            duplicates = checker.check(ownerTenantId, 0L, req.getCountry(), req.getMerchantName(),
                    req.getReceiptDate(), req.getInvoiceNo(), checkReceiptNum, req.getTotalPrice(), description);
            if (!duplicates.isEmpty() && !Boolean.TRUE.equals(req.getConfirmDuplicate())) {
                log.info("[保存] 检测到疑似重复 暂不入库 tenantId={} 命中{}条", ownerTenantId, duplicates.size());
                return new SaveReceiptResult(null, duplicates, true, false);
            }
            if (!duplicates.isEmpty()) {
                log.info("[保存] 用户已确认仍要报销 继续入库 命中{}条", duplicates.size());
            }
        }

        // 5. 流水号：表上 租户+流水号 有唯一约束不能为空
        // 前端未传时生成业务票据号 RC-yyyyMMdd-NNN 供前端展示与追溯
        String receiptNum;
        if (isBlank(req.getReceiptNum())) {
            String datePart = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
            receiptNum = receiptDao.nextReceiptNum(ownerTenantId, datePart);
        } else {
            receiptNum = checkReceiptNum;
        }

        String detailsJson = toJson(req.getItems());
        String warningsJson = toJson(req.getWarnings());

        // 用户确认后仍坚持入库的 持久化"疑似重复"标识 便于后续单据列表展示与审计
        int dupFlag = 0;
        String dupRemark = null;
        if (!duplicates.isEmpty()) {
            dupFlag = 1;
            dupRemark = buildDupRemark(duplicates);
        }

        // 6. 落库 得到新凭证ID
        long receiptId = receiptDao.insert(ownerTenantId, ownerUserId, receiptNum, req.getCountry().trim(),
                req.getExpenseType().trim(), req.getReceiptDate(), description, req.getTotalPrice(),
                req.getMerchantName(), req.getInvoiceNo(), req.getTaxAmount(), req.getTotalQuantity(),
                detailsJson, req.getConfidenceLevel(), warningsJson, req.getImageUrl(), dupFlag, dupRemark);
        if (dupFlag == 1) {
            log.info("[保存] 疑似重复票据已入库并标记 receiptId={} remark={}", receiptId, dupRemark);
        }
        log.info("[保存] 凭证已入库 receiptId={} tenantId={} merchant={}", receiptId, ownerTenantId, req.getMerchantName());

        // 7. 异步向量化 不阻塞保存响应（RAG开启时才有该 Bean）
        ReceiptVectorSyncService syncService = vectorSyncProvider.getIfAvailable();
        if (syncService != null) {
            taskExecutor.execute(() -> {
                try {
                    syncService.syncOne(receiptId);
                } catch (Exception e) {
                    // 向量化失败不影响凭证已保存 下次启动增量同步会重试
                    log.warn("[保存] 向量化失败 receiptId={} err={}", receiptId, e.getMessage());
                }
            });
        }

        return new SaveReceiptResult(receiptId, duplicates, false, dupFlag == 1);
    }

    /**
     * 构造疑似重复备注 记录命中的历史票据与相似度
     * 只取前3条避免过长 超出部分用"等N条"概括
     */
    private String buildDupRemark(List<DuplicateCandidate> duplicates) {
        StringBuilder sb = new StringBuilder("疑似重复:");
        int limit = Math.min(3, duplicates.size());
        for (int i = 0; i < limit; i++) {
            DuplicateCandidate candidate = duplicates.get(i);
            if (i > 0) {
                sb.append(",");
            }
            sb.append(candidate.receiptNum() != null ? candidate.receiptNum() : ("#" + candidate.receiptId()));
            sb.append("(").append(String.format("%.1f%%", candidate.similarity() * 100)).append(")");
        }
        if (duplicates.size() > limit) {
            sb.append(" 等").append(duplicates.size()).append("条");
        }
        return truncate(sb.toString(), 500);
    }

    /** 明细文本优先用前端传入 否则由 items 拼接："美工刀x2;刮刀x1" */
    private String buildDescription(SaveReceiptRequest req) {
        // 优先由明细拼接：查重指纹要求入库与识别两侧描述文本一致
        // 前端传入的概括性描述（如"等6项"）会让同一张票的指纹差异变大 相似度从0.99掉到0.86
        String fromItems = ReceiptFingerprint.buildItemsDescription(req.getItems());
        if (fromItems != null) {
            return truncate(fromItems, DESCRIPTION_MAX_LEN);
        }
        // 明细缺失时退回前端描述 保证不丢信息
        if (!isBlank(req.getDescription())) {
            return truncate(req.getDescription().trim(), DESCRIPTION_MAX_LEN);
        }
        // DESCRIPTION 非空约束 无明细时给占位值
        return "凭证";
    }

    /** 对象转 JSON 明细/警告存 CLOB 列 失败返回 null 不影响保存 */
    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("[保存] JSON序列化失败 err={}", e.getMessage());
            return null;
        }
    }

    private String truncate(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}

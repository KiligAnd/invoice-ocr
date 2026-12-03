package com.example.invoice.model.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.List;

/**
 * 凭证保存结果
 * duplicateCandidates 为空表示无疑似重复 不序列化
 * needConfirm=true 表示命中疑似重复且用户尚未确认 此时 receiptId 为空 数据未入库
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class SaveReceiptResult {
    // 新生成的凭证ID 未入库（待用户确认）时为空
    private Long receiptId;
    // 查重命中的疑似重复凭证列表（RAG关闭时为空）
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<DuplicateCandidate> duplicateCandidates;
    // 是否需要用户确认后才入库
    private boolean needConfirm;
    // 本次入库的凭证是否已标记为疑似重复（用户确认后坚持入库时为 true）
    private boolean dupFlag;

    public SaveReceiptResult(Long receiptId, List<DuplicateCandidate> duplicateCandidates,
                             boolean needConfirm, boolean dupFlag) {
        this.receiptId = receiptId;
        this.duplicateCandidates = duplicateCandidates;
        this.needConfirm = needConfirm;
        this.dupFlag = dupFlag;
    }
}

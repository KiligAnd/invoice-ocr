package com.example.invoice.controller;

import com.example.invoice.common.BizException;
import com.example.invoice.common.Result;
import com.example.invoice.dao.PromptChangeDao;
import com.example.invoice.dao.PromptDao;
import com.example.invoice.security.CurrentUser;
import com.example.invoice.service.PromptService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 变更单视图与双审批流：
 * /api/changes/my        本人所属租户的变更单（提交方跟踪进度）
 * /api/tenant/changes    企业审批箱（本租户ADMIN审企业单）
 * /api/platform/changes  平台审批箱（PLATFORM审个人单 批准时选 仅本人/并入基线）
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChangeController {

    private final PromptChangeDao changeDao;
    private final PromptDao promptDao;
    private final PromptService promptService;

    @Data
    public static class ApproveRequest {
        private String comment;
    }

    @Data
    public static class PlatformApproveRequest {
        private String applyTo;
        private String comment;
    }

    @Data
    public static class RejectRequest {
        private String comment;
    }

    /** 详情视图：含基准版与提案版全文（前端做结构化diff） */
    public record ChangeDetail(long id, long tenantId, String country, String sourceType, String status,
                               String reason, String badCase, long baseVersionId, String baseVersionNo,
                               String baseFragment, String proposedFragment) {
    }

    /** 我的提交（本租户视角 个人=自己的 企业=本租户全部） */
    @GetMapping("/changes/my")
    public Result<List<PromptChangeDao.ChangeBrief>> my(@AuthenticationPrincipal CurrentUser user,
                                                        @RequestParam(value = "status", required = false) String status) {
        return Result.success(changeDao.listByTenant(user.tenantId(), status));
    }

    // ==================== 企业审批箱 ====================

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/tenant/changes")
    public Result<List<PromptChangeDao.ChangeBrief>> tenantChanges(
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam(value = "status", required = false) String status) {
        return Result.success(changeDao.listByTenant(user.tenantId(), status));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/tenant/changes/{id}")
    public Result<ChangeDetail> tenantDetail(@AuthenticationPrincipal CurrentUser user,
                                             @PathVariable("id") long id) {
        PromptChangeDao.ChangeRow c = changeDao.findById(id)
                .orElseThrow(() -> new BizException("变更单不存在"));
        if (c.tenantId() != user.tenantId()) {
            throw new BizException("无权查看其他租户的变更单");
        }
        return Result.success(toDetail(c));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/tenant/changes/{id}/approve")
    public Result<String> tenantApprove(@AuthenticationPrincipal CurrentUser user,
                                        @PathVariable("id") long id, @RequestBody ApproveRequest req) {
        return Result.success(promptService.approveEnterprise(user, id, req.getComment()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/tenant/changes/{id}/reject")
    public Result<Void> tenantReject(@AuthenticationPrincipal CurrentUser user,
                                     @PathVariable("id") long id, @RequestBody RejectRequest req) {
        promptService.reject(user, id, req.getComment(), false);
        return Result.success(null);
    }

    // ==================== 平台审批箱 ====================

    @PreAuthorize("hasRole('PLATFORM')")
    @GetMapping("/platform/changes")
    public Result<List<PromptChangeDao.ChangeBrief>> platformChanges(
            @RequestParam(value = "status", required = false) String status) {
        return Result.success(changeDao.listForPlatform(status));
    }

    @PreAuthorize("hasRole('PLATFORM')")
    @GetMapping("/platform/changes/{id}")
    public Result<ChangeDetail> platformDetail(@PathVariable("id") long id) {
        PromptChangeDao.ChangeRow c = changeDao.findById(id)
                .orElseThrow(() -> new BizException("变更单不存在"));
        return Result.success(toDetail(c));
    }

    /** 批准：applyTo=TENANT仅该用户覆写 / BASELINE并入官方基线 */
    @PreAuthorize("hasRole('PLATFORM')")
    @PostMapping("/platform/changes/{id}/approve")
    public Result<String> platformApprove(@AuthenticationPrincipal CurrentUser user,
                                          @PathVariable("id") long id, @RequestBody PlatformApproveRequest req) {
        return Result.success(promptService.approvePlatform(user, id, req.getApplyTo(), req.getComment()));
    }

    @PreAuthorize("hasRole('PLATFORM')")
    @PostMapping("/platform/changes/{id}/reject")
    public Result<Void> platformReject(@AuthenticationPrincipal CurrentUser user,
                                       @PathVariable("id") long id, @RequestBody RejectRequest req) {
        promptService.reject(user, id, req.getComment(), true);
        return Result.success(null);
    }

    private ChangeDetail toDetail(PromptChangeDao.ChangeRow c) {
        PromptDao.VersionRow base = promptDao.findVersionById(c.baseVersionId()).orElse(null);
        return new ChangeDetail(c.id(), c.tenantId(), c.country(), c.sourceType(), c.status(),
                c.reason(), c.badCase(), c.baseVersionId(),
                base == null ? null : base.versionNo(),
                base == null ? null : base.fragment(),
                c.proposedFragment());
    }
}

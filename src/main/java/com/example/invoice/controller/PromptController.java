package com.example.invoice.controller;

import com.example.invoice.common.Result;
import com.example.invoice.dao.PromptDao;
import com.example.invoice.security.CurrentUser;
import com.example.invoice.service.PromptService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 提示词中心：查看/提交修改/版本历史/回滚/回归基线
 * 提交按角色自动分流：企业ADMIN直发覆写、PLATFORM直发基线、其余生成变更单待审
 */
@RestController
@RequestMapping("/api/prompts")
@RequiredArgsConstructor
public class PromptController {

    private final PromptDao promptDao;
    private final PromptService promptService;

    public record CountryView(String country, String effectiveVersion, boolean hasOverride) {
    }

    public record DetailView(String country, String versionNo, String source, String fragment) {
    }

    @Data
    public static class SubmitRequest {
        private String fragment;
        private String reason;
        private String badCase;
    }

    @Data
    public static class RollbackRequest {
        private Long versionId;
    }

    /** 国家清单：生效版本号 + 本租户覆写标记 */
    @GetMapping("/countries")
    public Result<List<CountryView>> countries(@AuthenticationPrincipal CurrentUser user) {
        List<CountryView> list = promptDao.baselineCountries().stream()
                .map(baseline -> {
                    boolean hasOverride = user != null && user.tenantId() != null
                            && promptDao.findPointerVersionId(user.tenantId(), baseline.country()).isPresent();
                    return new CountryView(baseline.country(), baseline.versionNo(), hasOverride);
                })
                .toList();
        return Result.success(list);
    }

    /** 单国当前生效提示词（覆写优先展示） */
    @GetMapping("/countries/{code}")
    public Result<DetailView> detail(@AuthenticationPrincipal CurrentUser user,
                                     @PathVariable("code") String code) {
        String country = code == null ? "" : code.trim().toUpperCase();
        Long tenantId = user == null ? null : user.tenantId();
        if (tenantId != null) {
            var override = promptDao.findPointerVersionId(tenantId, country)
                    .flatMap(promptDao::findVersionById).orElse(null);
            if (override != null) {
                return Result.success(new DetailView(country, override.versionNo(), "TENANT", override.fragment()));
            }
        }
        var baseline = promptDao.findPointerVersionId(0, country)
                .flatMap(promptDao::findVersionById)
                .orElseThrow(() -> new com.example.invoice.common.BizException("该国暂无提示词档案：" + country));
        return Result.success(new DetailView(country, baseline.versionNo(), "BASELINE", baseline.fragment()));
    }

    /** 提交修改：按角色分流直发/待审批 */
    @PutMapping("/countries/{code}")
    public Result<PromptService.SubmitResult> submit(@AuthenticationPrincipal CurrentUser user,
                                                     @PathVariable("code") String code,
                                                     @RequestBody SubmitRequest req) {
        String tenantType = promptService.tenantTypeOf(user);
        return Result.success(promptService.submit(user, tenantType, code,
                req.getFragment(), req.getReason(), req.getBadCase()));
    }

    /** 版本历史：官方基线 + 本租户 */
    @GetMapping("/countries/{code}/versions")
    public Result<Map<String, List<PromptDao.VersionBrief>>> versions(
            @AuthenticationPrincipal CurrentUser user, @PathVariable("code") String code) {
        return Result.success(promptService.versions(user, code));
    }

    /** 放弃覆写回归基线（本租户ADMIN） */
    @PostMapping("/countries/{code}/reset")
    public Result<Void> reset(@AuthenticationPrincipal CurrentUser user, @PathVariable("code") String code) {
        promptService.reset(user, code);
        return Result.success(null);
    }

    /** 回滚到历史版本（生成新版本 平台回基线 企业ADMIN回本租户） */
    @PostMapping("/countries/{code}/rollback")
    public Result<String> rollback(@AuthenticationPrincipal CurrentUser user, @PathVariable("code") String code,
                                   @RequestBody RollbackRequest req) {
        if (req.getVersionId() == null) {
            throw new com.example.invoice.common.BizException("versionId不能为空");
        }
        String tenantType = promptService.tenantTypeOf(user);
        return Result.success(promptService.rollback(user, tenantType, code, req.getVersionId()));
    }
}

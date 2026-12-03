package com.example.invoice.service;

import com.example.invoice.common.BizException;
import com.example.invoice.dao.PromptChangeDao;
import com.example.invoice.dao.PromptDao;
import com.example.invoice.dao.TenantDao;
import com.example.invoice.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 提示词中心编排：提交分流（直发/变更单）+ 双审批流 + 版本历史 + 回滚 + 回归基线
 * 权责：企业单=同租户ADMIN审 个人单与基线=PLATFORM审（单人）
 * 乐观锁：审批时base_version_id必须仍为当前生效版本 底版已变则要求重提
 * vatRates不开放编辑 新版本继承基准版本（勾稽参数属高风险 仅平台直改库）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromptService {

    private final PromptDao promptDao;
    private final PromptChangeDao changeDao;
    private final PromptResolver resolver;
    private final TenantDao tenantDao;
    private final AuditService auditService;

    public record SubmitResult(String mode, Long changeId, String versionNo) {
    }

    /** 提交修改：发布权者直发（企业ADMIN→租户覆写 PLATFORM→基线） 其余走变更单 */
    @Transactional
    public SubmitResult submit(CurrentUser user, String tenantType, String countryInput,
                               String fragment, String reason, String badCase) {
        String country = normalizeCountry(countryInput);
        requireBaseline(country);
        PromptValidator.validate(fragment);
        long baseVersionId = effectiveVersionId(user.tenantId(), country);
        String vatRatesJson = promptDao.findVersionById(baseVersionId)
                .map(PromptDao.VersionRow::vatRatesJson).orElse("[]");

        if (user.canPublishPrompt(tenantType)) {
            boolean toBaseline = user.isPlatform();
            Long versionTenant = toBaseline ? null : user.tenantId();
            long pointerTenant = toBaseline ? 0 : user.tenantId();
            long id = publish(versionTenant, pointerTenant, country, fragment, vatRatesJson,
                    reason == null || reason.isBlank() ? "直发更新" : reason, user.userId(), "DIRECT");
            auditService.log(user.tenantId(), user.userId(),
                    toBaseline ? "PROMPT_BASELINE_PUBLISH" : "PROMPT_TENANT_PUBLISH",
                    country, "版本=" + country + "-v" + id + " 提交人=" + user.email());
            log.info("提示词直发 country={} 租户={} 版本={}", country, user.tenantId(), country + "-v" + id);
            return new SubmitResult("PUBLISHED", null, country + "-v" + id);
        }

        String sourceType = "PERSONAL".equals(tenantType) ? "PERSONAL" : "ENTERPRISE_USER";
        long changeId = changeDao.insert(user.tenantId(), country, baseVersionId, fragment,
                reason, badCase, sourceType, user.userId());
        auditService.log(user.tenantId(), user.userId(), "PROMPT_SUBMIT", country,
                "变更单=" + changeId + " 类型=" + sourceType + " 基准=" + baseVersionId);
        log.info("提示词变更单创建 id={} country={} 类型={} 提交人={}", changeId, country, sourceType, user.email());
        return new SubmitResult("PENDING_REVIEW", changeId, null);
    }

    /** 企业审批：仅本租户ADMIN 审 ENTERPRISE_USER 单 */
    @Transactional
    public String approveEnterprise(CurrentUser admin, long changeId, String comment) {
        PromptChangeDao.ChangeRow c = loadPending(changeId);
        if (c.tenantId() != admin.tenantId()) {
            throw new BizException("无权审批其他租户的变更单");
        }
        if (!"ENTERPRISE_USER".equals(c.sourceType())) {
            throw new BizException("该变更单需平台管理员审批");
        }
        checkBaseUnchanged(c);
        String vatRatesJson = vatRatesOf(c.baseVersionId());
        long id = publish(c.tenantId(), c.tenantId(), c.country(), c.proposedFragment(), vatRatesJson,
                c.reason() == null ? "审批发布" : c.reason(), admin.userId(), "APPROVED");
        requireMarked(changeDao.markApproved(changeId, admin.userId(), "TENANT", comment));
        auditService.log(c.tenantId(), admin.userId(), "PROMPT_APPROVE", c.country(),
                "变更单=" + changeId + " 发布版本=" + c.country() + "-v" + id);
        return c.country() + "-v" + id;
    }

    /** 平台审批：仅PLATFORM 审 PERSONAL 单 applyTo=TENANT仅该租户覆写 / BASELINE并入官方基线 */
    @Transactional
    public String approvePlatform(CurrentUser platform, long changeId, String applyTo, String comment) {
        if (!"TENANT".equals(applyTo) && !"BASELINE".equals(applyTo)) {
            throw new BizException("applyTo 不合法，仅支持 TENANT/BASELINE");
        }
        PromptChangeDao.ChangeRow c = loadPending(changeId);
        if (!"PERSONAL".equals(c.sourceType())) {
            throw new BizException("企业变更单由该企业管理员审批");
        }
        checkBaseUnchanged(c);
        String vatRatesJson = vatRatesOf(c.baseVersionId());
        boolean toBaseline = "BASELINE".equals(applyTo);
        Long versionTenant = toBaseline ? null : c.tenantId();
        long pointerTenant = toBaseline ? 0 : c.tenantId();
        long id = publish(versionTenant, pointerTenant, c.country(), c.proposedFragment(), vatRatesJson,
                c.reason() == null ? "审批发布" : c.reason(), platform.userId(), "APPROVED");
        requireMarked(changeDao.markApproved(changeId, platform.userId(), applyTo, comment));
        auditService.log(c.tenantId(), platform.userId(),
                toBaseline ? "PROMPT_BASELINE_APPROVE" : "PROMPT_TENANT_APPROVE", c.country(),
                "变更单=" + changeId + " 生效范围=" + applyTo + " 版本=" + c.country() + "-v" + id);
        return c.country() + "-v" + id;
    }

    /** 驳回：scope=ENTERPRISE(同租户ADMIN) / PLATFORM */
    @Transactional
    public void reject(CurrentUser reviewer, long changeId, String comment, boolean platformScope) {
        PromptChangeDao.ChangeRow c = loadPending(changeId);
        if (platformScope) {
            if (!"PERSONAL".equals(c.sourceType())) {
                throw new BizException("企业变更单由该企业管理员审批");
            }
        } else {
            if (c.tenantId() != reviewer.tenantId()) {
                throw new BizException("无权审批其他租户的变更单");
            }
            if (!"ENTERPRISE_USER".equals(c.sourceType())) {
                throw new BizException("该变更单需平台管理员审批");
            }
        }
        if (comment == null || comment.isBlank()) {
            throw new BizException("驳回必须填写原因");
        }
        requireMarked(changeDao.markRejected(changeId, reviewer.userId(), comment));
        auditService.log(c.tenantId(), reviewer.userId(), "PROMPT_REJECT", c.country(), "变更单=" + changeId);
    }

    /** 回滚：生成新版本指向历史内容（发布权者操作 平台回滚基线 企业ADMIN回滚本租户） */
    @Transactional
    public String rollback(CurrentUser user, String tenantType, String countryInput, long versionId) {
        String country = normalizeCountry(countryInput);
        PromptDao.VersionRow target = promptDao.findVersionById(versionId)
                .orElseThrow(() -> new BizException("目标版本不存在"));
        if (!user.canPublishPrompt(tenantType)) {
            throw new BizException("无提示词发布权（个人用户覆写由平台管理）");
        }
        if (user.isPlatform()) {
            if (target.tenantId() != null) {
                throw new BizException("平台仅可回滚官方基线版本");
            }
            long id = publish(null, 0, country, target.fragment(), target.vatRatesJson(),
                    "回滚至" + target.versionNo(), user.userId(), "ROLLBACK");
            auditService.log(null, user.userId(), "PROMPT_BASELINE_ROLLBACK", country,
                    "回滚至=" + target.versionNo() + " 新版本=" + country + "-v" + id);
            return country + "-v" + id;
        }
        if (target.tenantId() == null || target.tenantId() != user.tenantId()) {
            throw new BizException("仅可回滚本租户的历史版本");
        }
        long id = publish(user.tenantId(), user.tenantId(), country, target.fragment(), target.vatRatesJson(),
                "回滚至" + target.versionNo(), user.userId(), "ROLLBACK");
        auditService.log(user.tenantId(), user.userId(), "PROMPT_TENANT_ROLLBACK", country,
                "回滚至=" + target.versionNo() + " 新版本=" + country + "-v" + id);
        return country + "-v" + id;
    }

    /** 回归基线：删除本租户覆写指针 重新跟随平台基线（本租户ADMIN即可 个人用户可清自己的覆写） */
    @Transactional
    public void reset(CurrentUser user, String countryInput) {
        String country = normalizeCountry(countryInput);
        if (user.tenantId() == null) {
            throw new BizException("平台管理员无租户覆写可清除");
        }
        promptDao.deletePointer(user.tenantId(), country);
        resolver.invalidateTenant(user.tenantId(), country);
        auditService.log(user.tenantId(), user.userId(), "PROMPT_RESET", country, "放弃覆写回归基线");
    }

    /** 版本历史：官方基线 + 本租户（如有） */
    public Map<String, List<PromptDao.VersionBrief>> versions(CurrentUser user, String countryInput) {
        String country = normalizeCountry(countryInput);
        List<PromptDao.VersionBrief> tenant = user.tenantId() == null
                ? List.of() : promptDao.versions(user.tenantId(), country);
        return Map.of("baseline", promptDao.versions(null, country), "tenant", tenant);
    }

    /** 当前用户租户类型（无租户=平台 返回null） */
    public String tenantTypeOf(CurrentUser user) {
        return user.tenantId() == null ? null
                : tenantDao.findById(user.tenantId()).map(TenantDao.TenantRow::type).orElse(null);
    }

    /** 发布核心：新版本 + 指针 + 按范围精准失效缓存 */
    private long publish(Long versionTenantId, long pointerTenantId, String country, String fragment,
                         String vatRatesJson, String changelog, long createdBy, String source) {
        long id = promptDao.insertVersionAuto(versionTenantId, country, fragment, vatRatesJson, changelog, createdBy, source);
        promptDao.upsertPointer(pointerTenantId, country, id);
        if (versionTenantId == null) {
            resolver.invalidateBaseline(country);
        } else {
            resolver.invalidateTenant(pointerTenantId, country);
        }
        return id;
    }

    private PromptChangeDao.ChangeRow loadPending(long changeId) {
        PromptChangeDao.ChangeRow c = changeDao.findById(changeId)
                .orElseThrow(() -> new BizException("变更单不存在"));
        if (!"PENDING".equals(c.status())) {
            throw new BizException("该变更单已处理（当前状态：" + c.status() + "）");
        }
        return c;
    }

    /** 乐观锁：底版已变（他人已发布）则拒绝 要求基于最新版重提 */
    private void checkBaseUnchanged(PromptChangeDao.ChangeRow c) {
        long current = effectiveVersionId(c.tenantId(), c.country());
        if (current != c.baseVersionId()) {
            throw new BizException("底版已更新（有新版本先行发布），请基于最新版本重新提交变更");
        }
    }

    private long effectiveVersionId(Long tenantId, String country) {
        if (tenantId != null) {
            var tenantPointer = promptDao.findPointerVersionId(tenantId, country);
            if (tenantPointer.isPresent()) {
                return tenantPointer.get();
            }
        }
        return promptDao.findPointerVersionId(0, country)
                .orElseThrow(() -> new BizException("该国暂无提示词档案：" + country));
    }

    private String vatRatesOf(long versionId) {
        return promptDao.findVersionById(versionId).map(PromptDao.VersionRow::vatRatesJson).orElse("[]");
    }

    private void requireBaseline(String country) {
        if (promptDao.findPointerVersionId(0, country).isEmpty()) {
            throw new BizException("该国暂无提示词档案：" + country);
        }
    }

    private void requireMarked(boolean marked) {
        if (!marked) {
            throw new BizException("处理失败：该变更单刚被他人处理，请刷新");
        }
    }

    private String normalizeCountry(String input) {
        if (input == null) {
            throw new BizException("国家标识不能为空");
        }
        String c = input.trim().toUpperCase();
        if (!c.matches("[A-Z]{2}")) {
            throw new BizException("国家标识不合法：" + input + "（ISO 3166-1两位字母，如 PH/CN）");
        }
        return c;
    }
}

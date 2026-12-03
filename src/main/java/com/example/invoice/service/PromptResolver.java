package com.example.invoice.service;

import com.example.invoice.dao.PromptDao;
import com.example.invoice.model.enums.CountryProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提示词三层解析器：租户覆写优先 -> 官方基线兜底 -> 枚举最终兜底（DB空/演示模式）
 * 缓存key=tenantId|country 发布/回滚按key精准失效 基线变更失效该国家全部租户缓存
 */
@Service
@RequiredArgsConstructor
public class PromptResolver {

    private final PromptDao promptDao;
    private final Map<String, Resolved> cache = new ConcurrentHashMap<>();

    /** fragment=提示词片段 vatRates=勾稽税率 null表示不勾稽 source=BASELINE/TENANT/ENUM */
    public record Resolved(String fragment, double[] vatRates, String versionNo, String source) {
    }

    public Resolved resolve(Long tenantId, String country) {
        String key = (tenantId == null ? 0 : tenantId) + "|" + country;
        Resolved cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        Resolved resolved;
        // 1. 租户覆写
        if (tenantId != null) {
            Resolved tenant = loadVersion(tenantId, country, "TENANT");
            if (tenant != null) {
                resolved = tenant;
                cache.put(key, resolved);
                return resolved;
            }
        }
        // 2. 官方基线（tenant=0指针行）
        Resolved baseline = loadVersion(0, country, "BASELINE");
        if (baseline != null) {
            resolved = baseline;
        } else {
            // 3. 枚举最终兜底：DB无基线（首次启动seed前/演示模式）保证识别服务不断链
            CountryProfile profile = CountryProfile.of(country);
            resolved = new Resolved(
                    profile == null ? CountryProfile.fragmentOf(country) : profile.getFragment(),
                    profile == null ? null : (profile.getVatRates().length == 0 ? null : profile.getVatRates()),
                    "enum", "ENUM");
        }
        cache.put(key, resolved);
        return resolved;
    }

    /** 租户级失效（发布/回滚覆写） */
    public void invalidateTenant(long tenantId, String country) {
        cache.remove(tenantId + "|" + country);
    }

    /** 基线变更失效：影响所有回落基线的租户 有覆写的租户重算后结果不变 无害 */
    public void invalidateBaseline(String country) {
        String suffix = "|" + country;
        cache.keySet().removeIf(k -> k.endsWith(suffix));
    }

    private Resolved loadVersion(long pointerTenantId, String country, String source) {
        return promptDao.findPointerVersionId(pointerTenantId, country)
                .flatMap(promptDao::findVersionById)
                .map(v -> new Resolved(v.fragment(),
                        promptDao.parseVatRates(v.vatRatesJson()), v.versionNo(), source))
                .orElse(null);
    }
}

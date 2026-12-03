package com.example.invoice.seed;

import com.example.invoice.dao.PromptDao;
import com.example.invoice.dao.TenantDao;
import com.example.invoice.dao.UserDao;
import com.example.invoice.model.enums.CountryProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 产品化种子（幂等）：
 * 1. 平台管理员账号（单人 兜底密码BCrypt 不走注册）
 * 2. CountryProfile枚举9国 -> OCR_PROMPT_VERSION官方基线 + tenant=0生效指针
 * 已存在即跳启 可重复启动
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductSeeder implements CommandLineRunner {

    private final UserDao userDao;
    private final TenantDao tenantDao;
    private final PromptDao promptDao;
    private final BCryptPasswordEncoder passwordEncoder;

    @Value("${ocr.platform.email}")
    private String platformEmail;
    @Value("${ocr.platform.password}")
    private String platformPassword;

    @Override
    public void run(String... args) {
        try {
            long platformUserId = seedPlatformAdmin();
            seedBaselinePrompts(platformUserId);
        } catch (Exception e) {
            log.error("种子执行失败（不影响已存在数据）: {}", e.getMessage());
        }
    }

    /** 平台管理员：不存在则建 密码仅首建时哈希落库 改密走DB/运维 */
    private long seedPlatformAdmin() {
        return userDao.findByEmail(platformEmail.toLowerCase())
                .map(UserDao.UserRow::id)
                .orElseGet(() -> {
                    long id = userDao.insert(null, platformEmail.toLowerCase(),
                            passwordEncoder.encode(platformPassword), "PLATFORM");
                    log.info("平台管理员已创建 email={}（请尽快修改兜底密码）", platformEmail);
                    return id;
                });
    }

    /** 枚举9国迁入官方基线：有指针即跳过（后续基线演进走平台审批流 不再动枚举） */
    private void seedBaselinePrompts(long platformUserId) {
        int created = 0;
        for (CountryProfile profile : CountryProfile.values()) {
            String country = profile.name();
            if (promptDao.findPointerVersionId(0, country).isPresent()) {
                continue;
            }
            long versionId = promptDao.insertVersion(null, country, country + "-v3.27",
                    profile.getFragment(), promptDao.toVatRatesJson(profile.getVatRates()),
                    "CountryProfile枚举迁移（P1基线seed）", platformUserId, "MIGRATION");
            promptDao.upsertPointer(0, country, versionId);
            created++;
        }
        log.info("官方基线seed完成 本次新建{}国 国家提示词此后由OCR_PROMPT_VERSION承载", created);
    }
}

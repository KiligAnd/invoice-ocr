package com.example.invoice.service;

import com.example.invoice.common.BizException;
import com.example.invoice.dao.LoginCodeDao;
import com.example.invoice.dao.TenantDao;
import com.example.invoice.dao.UserDao;
import com.example.invoice.security.JwtService;
import com.example.invoice.security.UserAuthCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 认证服务：邮箱验证码登录 + 个人/企业注册 + 平台管理员登录（验证码+兜底密码双因子）
 * 防滥用：60s冷却/每日上限/错5次作废/存哈希 防枚举：发码接口不泄露注册状态
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$");
    private final SecureRandom random = new SecureRandom();

    private final LoginCodeDao loginCodeDao;
    private final UserDao userDao;
    private final TenantDao tenantDao;
    private final JwtService jwtService;
    private final MailService mailService;
    private final AuditService auditService;
    private final UserAuthCache userAuthCache;
    private final BCryptPasswordEncoder passwordEncoder;

    @Value("${ocr.code.ttl-minutes:5}")
    private int ttlMinutes;
    @Value("${ocr.code.cooldown-seconds:60}")
    private int cooldownSeconds;
    @Value("${ocr.code.daily-limit:10}")
    private int dailyLimit;
    @Value("${ocr.code.max-attempts:5}")
    private int maxAttempts;
    @Value("${ocr.code.log-plaintext:false}")
    private boolean logPlaintext;

    public record LoginResult(String token, String email, String role,
                              Long tenantId, String tenantType, String tenantName, String tenantCode) {
    }

    public record RegisterResult(String email, String role, String tenantType, String tenantCode) {
    }

    /** 发送登录验证码 无论邮箱是否注册均返回成功文案（防枚举） */
    public void sendCode(String emailInput) {
        String email = normalizeEmail(emailInput);
        loginCodeDao.cleanOld();
        if (loginCodeDao.existsRecent(email, cooldownSeconds)) {
            throw new BizException("发送过于频繁，请" + cooldownSeconds + "秒后再试");
        }
        if (loginCodeDao.countToday(email) >= dailyLimit) {
            throw new BizException("今日验证码发送次数已达上限，请明天再试");
        }
        String code = String.valueOf(100000 + random.nextInt(900000));
        loginCodeDao.insert(email, sha256(code), LocalDateTime.now().plusMinutes(ttlMinutes));
        mailService.sendLoginCode(email, code, ttlMinutes);
        if (logPlaintext) {
            log.warn("[DEV ONLY] 验证码 {} -> {}（ocr.code.log-plaintext=true 上线必须关闭）", code, email);
        }
    }

    /** 验证码登录：校验码 -> 校验用户 -> 签发JWT（首登即完成邮箱所有权验证） */
    public LoginResult login(String emailInput, String code) {
        String email = normalizeEmail(emailInput);
        verifyCode(email, code);
        UserDao.UserRow user = userDao.findByEmail(email)
                .orElseThrow(() -> new BizException("该邮箱未注册，请先注册"));
        if (!"ACTIVE".equals(user.status())) {
            throw new BizException("账号已停用，请联系管理员");
        }
        userDao.updateLastLogin(user.id());
        TenantDao.TenantRow tenant = user.tenantId() == null ? null : tenantDao.findById(user.tenantId()).orElse(null);
        auditService.log(user.tenantId(), user.id(), "LOGIN", "USER", email);
        String token = jwtService.issue(user.id(), user.tenantId(), user.role(), user.tokenVersion());
        return new LoginResult(token, user.email(), user.role(),
                tenant == null ? null : tenant.id(), tenant == null ? null : tenant.type(),
                tenant == null ? null : tenant.name(), tenant == null ? null : tenant.code());
    }

    /** 平台管理员登录：验证码 + 兜底密码双因子 */
    public LoginResult platformLogin(String emailInput, String code, String password) {
        String email = normalizeEmail(emailInput);
        verifyCode(email, code);
        UserDao.UserRow user = userDao.findByEmail(email)
                .orElseThrow(() -> new BizException("账号不存在"));
        if (!"PLATFORM".equals(user.role())) {
            throw new BizException("非平台管理员账号");
        }
        if (user.passwordHash() == null || !passwordEncoder.matches(password, user.passwordHash())) {
            throw new BizException("兜底密码错误");
        }
        userDao.updateLastLogin(user.id());
        auditService.log(null, user.id(), "PLATFORM_LOGIN", "USER", email);
        String token = jwtService.issue(user.id(), null, user.role(), user.tokenVersion());
        return new LoginResult(token, user.email(), user.role(), null, null, null, null);
    }

    /** 注册：个人/企业 建租户+ADMIN用户（免激活 假邮箱因收不到登录验证码天然自愈） */
    @Transactional
    public RegisterResult register(String type, String emailInput, String companyName) {
        String email = normalizeEmail(emailInput);
        if (!"PERSONAL".equals(type) && !"ENTERPRISE".equals(type)) {
            throw new BizException("注册类型不合法，仅支持 PERSONAL/ENTERPRISE");
        }
        if (userDao.findByEmail(email).isPresent()) {
            throw new BizException("该邮箱已注册，请直接登录");
        }
        String tenantName = null;
        if ("ENTERPRISE".equals(type)) {
            if (companyName == null || companyName.trim().length() < 2 || companyName.trim().length() > 100) {
                throw new BizException("企业名称必填（2-100字）");
            }
            tenantName = companyName.trim();
            if (tenantDao.findByName(tenantName).isPresent()) {
                throw new BizException("企业名称已被注册，请更换或联系管理员");
            }
        }
        long tenantId = tenantDao.insert(type, tenantName);
        userDao.insert(tenantId, email, null, "ADMIN");
        auditService.log(tenantId, null, "REGISTER", "TENANT", type + " " + email
                + (tenantName == null ? "" : " " + tenantName));
        String tenantCode = tenantDao.findById(tenantId).map(TenantDao.TenantRow::code).orElse(null);
        log.info("注册完成 type={} email={} tenantId={}", type, email, tenantId);
        return new RegisterResult(email, "ADMIN", type, tenantCode);
    }

    /** 登出：tokenVersion+1 全端令牌立即作废（同步失效认证缓存） */
    public void logout(Long userId, Long tenantId) {
        userDao.bumpTokenVersion(userId);
        userAuthCache.invalidate(userId);
        auditService.log(tenantId, userId, "LOGOUT", "USER", null);
    }

    /** 验证码核销：存在/未用/未过期（SQL过滤）/未超错次 且哈希命中 */
    private void verifyCode(String email, String code) {
        LoginCodeDao.CodeRow row = loginCodeDao.latestUnused(email)
                .orElseThrow(() -> new BizException("验证码错误或已过期"));
        if (row.attempts() >= maxAttempts) {
            throw new BizException("验证码错误或已过期");
        }
        if (!row.codeHash().equals(sha256(code))) {
            loginCodeDao.incAttempts(row.id());
            throw new BizException("验证码错误或已过期");
        }
        loginCodeDao.markUsed(row.id());
    }

    /** 邮箱归一化：去空格+小写 全局唯一标识统一口径 */
    private String normalizeEmail(String input) {
        if (input == null) {
            throw new BizException("邮箱不能为空");
        }
        String email = input.trim().toLowerCase();
        if (!EMAIL_PATTERN.matcher(email).matches() || email.length() > 320) {
            throw new BizException("邮箱格式不合法");
        }
        return email;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new BizException("系统异常");
        }
    }
}

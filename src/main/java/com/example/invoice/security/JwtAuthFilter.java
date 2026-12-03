package com.example.invoice.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * JWT认证过滤器：Bearer令牌 -> 校验签名/有效期 -> 比对缓存中的tokenVersion与状态 -> 装载CurrentUser
 * 用户信息走60s缓存（UserAuthCache） 登出/停用主动失效
 * 关键区分：DB故障(503)≠令牌无效(401) 连接池重建窗口不得误杀登录态（公网库空闲连接被掐的教训）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserAuthCache userAuthCache;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                Claims claims = jwtService.parse(header.substring(7));
                long userId = Long.parseLong(claims.getSubject());
                var user = userAuthCache.get(userId).orElse(null);
                if (user != null && "ACTIVE".equals(user.status())
                        && user.tokenVersion() == claims.get("tv", Long.class)) {
                    CurrentUser current = new CurrentUser(user.id(), user.tenantId(), user.role(), user.email());
                    var auth = new UsernamePasswordAuthenticationToken(current, null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + user.role())));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } catch (DataAccessException e) {
                // 用户存储暂不可用：不是令牌问题 不清登录态 返回503让前端稍后重试
                log.warn("认证存储暂不可用（连接池重建中?）: {}", e.getMostSpecificCause().getMessage());
                response.setStatus(503);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.getWriter().write("{\"code\":503,\"msg\":\"服务暂时不可用，请稍后重试\",\"data\":null}");
                return;
            } catch (Exception e) {
                // 令牌无效/过期/篡改：按未认证处理 由入口点返回401
                log.debug("JWT校验失败: {}", e.getMessage());
            }
        }
        chain.doFilter(request, response);
    }
}

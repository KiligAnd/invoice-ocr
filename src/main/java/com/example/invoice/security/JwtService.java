package com.example.invoice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * JWT签发与解析 claims: tid=租户ID(平台为null) role=角色 tv=tokenVersion(登出作废)
 */
@Service
public class JwtService {

    @Value("${ocr.jwt.secret}")
    private String secret;
    @Value("${ocr.jwt.expire-days}")
    private long expireDays;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String issue(Long userId, Long tenantId, String role, long tokenVersion) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("tid", tenantId)
                .claim("role", role)
                .claim("tv", tokenVersion)
                .issuedAt(new Date())
                .expiration(Date.from(Instant.now().plus(expireDays, ChronoUnit.DAYS)))
                .signWith(key())
                .compact();
    }

    /** 解析失败（过期/篡改）抛JwtException 由过滤器捕获 */
    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key()).build().parseSignedClaims(token).getPayload();
    }
}

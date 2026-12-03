package com.example.invoice.security;

import com.example.invoice.dao.UserDao;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 认证用户缓存（60s TTL）：认证过滤器不再每请求查库
 * 作用：①公网库空闲连接被掐的重建窗口内登录态不受影响 ②大幅减少每请求DB往返
 * 登出/停用时主动invalidate保证即时作废 未invalidate的变更(如停用)最迟60s生效
 */
@Component
@RequiredArgsConstructor
public class UserAuthCache {

    private static final long TTL_MILLIS = 60_000;

    private record Cached(Optional<UserDao.UserRow> user, long expireAt) {
    }

    private final UserDao userDao;
    private final Map<Long, Cached> cache = new ConcurrentHashMap<>();

    /** 查用户（含负结果缓存 防伪造token打库） DB异常原样抛出由调用方区分503 */
    public Optional<UserDao.UserRow> get(long userId) throws DataAccessException {
        Cached cached = cache.get(userId);
        if (cached != null && cached.expireAt() > System.currentTimeMillis()) {
            return cached.user();
        }
        Optional<UserDao.UserRow> loaded = userDao.findById(userId);
        cache.put(userId, new Cached(loaded, System.currentTimeMillis() + TTL_MILLIS));
        return loaded;
    }

    /** 登出/停用/改密后调用：令该用户认证信息立即失效 */
    public void invalidate(long userId) {
        cache.remove(userId);
    }
}

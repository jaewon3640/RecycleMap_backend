package com.example.RecycleProject.auth.internal.token;

import com.example.RecycleProject.auth.internal.constants.RedisKeys;
import com.example.RecycleProject.auth.internal.jwt.RefreshLock;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class RedisTokenStore implements TokenStore {

    private static final Duration REFRESH_TTL = Duration.ofDays(14);

    private final RedisTemplate<String, Object> redisTemplate;
    private final RefreshLock refreshLock;

    @Override
    public void saveRefresh(Long userId, String refreshToken) {
        redisTemplate.opsForValue().set(RedisKeys.refresh(userId), refreshToken, REFRESH_TTL);
    }

    @Override
    public boolean matchesRefresh(Long userId, String refreshToken) {
        Object stored = redisTemplate.opsForValue().get(RedisKeys.refresh(userId));
        return stored != null && stored.equals(refreshToken);
    }

    @Override
    public void deleteRefresh(Long userId) {
        redisTemplate.delete(RedisKeys.refresh(userId));
    }

    @Override
    public void blacklist(String accessToken, Duration ttl) {
        redisTemplate.opsForValue().set(RedisKeys.blacklist(accessToken), "logout", ttl);
    }

    @Override
    public boolean isBlacklisted(String accessToken) {
        return redisTemplate.hasKey(RedisKeys.blacklist(accessToken));
    }

    @Override
    public Optional<String> tryLock(Long userId) {
        return refreshLock.tryLock(userId);
    }

    @Override
    public boolean unlock(Long userId, String lockToken) {
        return refreshLock.unlock(userId, lockToken);
    }
}

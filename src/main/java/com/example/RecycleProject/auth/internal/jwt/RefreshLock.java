package com.example.RecycleProject.auth.internal.jwt;

import com.example.RecycleProject.auth.internal.constants.RedisKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 같은 유저의 refresh 동시 처리를 막는 Redis 락 (SET NX PX).
 * <p>
 * 락 값은 요청마다 새 UUID 다. 해제는 Lua 스크립트로 "저장된 값이 내 UUID 일 때만 DEL" 을 원자적으로 한다.
 * 예전처럼 값 "1" + 무조건 DEL 이면, 작업이 TTL 을 넘겨 락이 만료된 뒤 다른 요청 B 가 잡은 락을
 * 늦게 끝난 요청 A 가 지워 버린다 (refactoring.md 9).
 */
@Component
@RequiredArgsConstructor
public class RefreshLock {

    static final Duration TTL = Duration.ofSeconds(10);

    private static final RedisScript<Long> RELEASE_IF_OWNER = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;

    /** 락을 잡으면 소유 토큰(UUID)을, 이미 다른 요청이 잡고 있으면 empty 를 돌려준다. */
    public Optional<String> tryLock(Long userId) {
        String token = UUID.randomUUID().toString();
        Boolean acquired = redis.opsForValue().setIfAbsent(RedisKeys.refreshLock(userId), token, TTL);
        return Boolean.TRUE.equals(acquired) ? Optional.of(token) : Optional.empty();
    }

    /** 내 토큰일 때만 지운다. 지웠으면 true, 이미 만료됐거나 남의 락이면 false. */
    public boolean unlock(Long userId, String token) {
        Long deleted = redis.execute(RELEASE_IF_OWNER, List.of(RedisKeys.refreshLock(userId)), token);
        return deleted != null && deleted == 1L;
    }
}

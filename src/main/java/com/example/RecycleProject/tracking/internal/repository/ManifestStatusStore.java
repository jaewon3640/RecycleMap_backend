package com.example.RecycleProject.tracking.internal.repository;

import com.example.RecycleProject.manifest.ManifestStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 관제용 인계서 상태: Redis Hash manifest:status:{id} = {status, outboxId}, TTL 7일 (계약 §3b-2). */
@Repository
@RequiredArgsConstructor
public class ManifestStatusStore {

    static final Duration TTL = Duration.ofDays(7);

    /** 더 큰 outboxId 만 받아들인다: 같은 이벤트가 또 와도(중복), 옛 이벤트가 늦게 와도(순서 역전) 바뀌지 않는다. */
    private static final RedisScript<Long> UPDATE_IF_NEWER = RedisScript.of("""
            local current = redis.call('HGET', KEYS[1], 'outboxId')
            if current and tonumber(current) >= tonumber(ARGV[2]) then return 0 end
            redis.call('HSET', KEYS[1], 'status', ARGV[1], 'outboxId', ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return 1""", Long.class);

    private final StringRedisTemplate redis;

    /** 바뀌었으면 true, 이미 반영됐거나 더 옛 이벤트면 false. */
    public boolean updateIfNewer(long manifestId, ManifestStatus status, long outboxId) {
        return redis.execute(UPDATE_IF_NEWER, List.of(key(manifestId)), status.name(), String.valueOf(outboxId),
                String.valueOf(TTL.toSeconds())) == 1;
    }

    /** Redis 에 없는 인계서는 결과에 없다 → 부르는 쪽이 DB 값을 쓴다. */
    public Map<Long, ManifestStatus> find(List<Long> manifestIds) {
        if (manifestIds.isEmpty()) return Map.of();
        byte[] field = "status".getBytes(StandardCharsets.UTF_8);
        List<Object> values = redis.executePipelined((RedisCallback<Object>) connection -> {
            for (Long id : manifestIds) connection.hashCommands().hGet(key(id).getBytes(StandardCharsets.UTF_8), field);
            return null;
        });
        Map<Long, ManifestStatus> found = new HashMap<>();
        for (int i = 0; i < manifestIds.size(); i++) {
            if (values.get(i) != null) found.put(manifestIds.get(i), ManifestStatus.valueOf((String) values.get(i)));
        }
        return found;
    }

    private static String key(long manifestId) {
        return "manifest:status:" + manifestId;
    }
}

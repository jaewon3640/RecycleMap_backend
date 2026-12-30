package com.example.RecycleProject.tracking.internal.repository;

import com.example.RecycleProject.tracking.internal.domain.Position;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 차량의 최신 위치: Redis Hash vehicle:pos:{id}. recordedAt 은 epoch 밀리초로 둔다 (Lua 에서 숫자로 비교하려고). */
@Repository
@RequiredArgsConstructor
public class PositionStore {

    private static final int FIELDS = 6;

    /**
     * 저장된 recordedAt 보다 새것일 때만 바꾼다. 비교와 쓰기가 Lua 하나라서 그 사이에 다른 소비자가 끼어들 수 없다.
     * KEYS = 차량마다 하나, ARGV = 차량마다 recordedAt, lat, lng, speedKmh, heading, dispatchId (없는 값은 빈 문자열)
     */
    private static final RedisScript<Long> UPDATE_IF_NEWER = RedisScript.of("""
            local updated = 0
            for i, key in ipairs(KEYS) do
              local a = (i - 1) * 6
              local current = redis.call('HGET', key, 'recordedAt')
              if not current or tonumber(ARGV[a + 1]) > tonumber(current) then
                redis.call('HSET', key, 'recordedAt', ARGV[a + 1], 'lat', ARGV[a + 2], 'lng', ARGV[a + 3],
                           'speedKmh', ARGV[a + 4], 'heading', ARGV[a + 5], 'dispatchId', ARGV[a + 6])
                updated = updated + 1
              end
            end
            return updated""", Long.class);

    private final StringRedisTemplate redis;

    /** 바뀐 차량 수를 돌려준다. */
    public long updateIfNewer(List<Position> positions) {
        if (positions.isEmpty()) return 0;
        List<String> keys = new ArrayList<>(positions.size());
        List<String> args = new ArrayList<>(positions.size() * FIELDS);
        for (Position p : positions) {
            keys.add(key(p.vehicleId()));
            args.add(String.valueOf(p.recordedAt().toEpochMilli()));
            args.add(String.valueOf(p.lat()));
            args.add(String.valueOf(p.lng()));
            args.add(text(p.speedKmh()));
            args.add(text(p.heading()));
            args.add(text(p.dispatchId()));
        }
        return redis.execute(UPDATE_IF_NEWER, keys, args.toArray());
    }

    /** 위치가 없는 차량은 결과에 없다. 차량이 몇 대든 왕복은 한 번 (파이프라인). */
    public Map<Long, Position> find(List<Long> vehicleIds) {
        if (vehicleIds.isEmpty()) return Map.of();
        List<Object> hashes = redis.executePipelined((RedisCallback<Object>) connection -> {
            for (Long id : vehicleIds) connection.hashCommands().hGetAll(key(id).getBytes(StandardCharsets.UTF_8));
            return null;
        });
        Map<Long, Position> found = new HashMap<>();
        for (int i = 0; i < vehicleIds.size(); i++) {
            @SuppressWarnings("unchecked") Map<String, String> h = (Map<String, String>) hashes.get(i);
            if (h == null || h.isEmpty()) continue;
            found.put(vehicleIds.get(i), new Position(vehicleIds.get(i), Double.parseDouble(h.get("lat")), Double.parseDouble(h.get("lng")),
                    number(h.get("speedKmh")), number(h.get("heading")), Instant.ofEpochMilli(Long.parseLong(h.get("recordedAt"))),
                    h.get("dispatchId").isEmpty() ? null : Long.valueOf(h.get("dispatchId"))));
        }
        return found;
    }

    private static String key(long vehicleId) {
        return "vehicle:pos:" + vehicleId;
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static Double number(String value) {
        return value.isEmpty() ? null : Double.valueOf(value);
    }
}

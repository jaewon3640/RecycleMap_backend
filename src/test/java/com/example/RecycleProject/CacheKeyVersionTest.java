package com.example.RecycleProject;

import com.example.RecycleProject.auth.internal.constants.RedisKeys;
import com.example.RecycleProject.auth.internal.token.TokenStore;
import com.example.RecycleProject.common.config.RedisConfig;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 이전 버전이 옛 키 형식("{캐시 이름}::{key}")과 옛 클래스 이름(@class)으로 남긴 캐시 항목이
 * 배포 후 500 을 내지 않는지 확인한다. 옛 항목은 무시되고(miss) TTL 이 끝날 때까지 그대로 남는다.
 */
class CacheKeyVersionTest extends BaseTest {

    private static final String STALE = "STALE-FROM-OLD-VERSION";
    private static final Duration SEED_TTL = Duration.ofMinutes(1);

    private static final String ONE_URL = "/api/trash-detail/one-trash?regionId=1&category=PLASTIC";
    private static final String ALL_URL = "/api/trash-detail/all-trash?regionId=1&category=PLASTIC";
    private static final String SCHEDULE_URL = "/api/schedules/region/1";

    private static final String OLD_ONE_KEY = "trashDetailOne::1:PLASTIC";
    private static final String OLD_ALL_KEY = "trashDetailAll::all:1:PLASTIC";
    private static final String OLD_SCHEDULE_KEY = "schedule::1";

    private static final String OLD_DETAIL = """
            {"@class":"com.example.RecycleProject.DTO.TrashDetailDTO$Response","id":1,\
            "itemName":"%1$s","category":"PLASTIC","method":"%1$s","treatment":"%1$s","caution":"%1$s","cityName":"%1$s"}"""
            .formatted(STALE);
    private static final String OLD_SCHEDULE = """
            {"@class":"com.example.RecycleProject.DTO.DisposalScheduleResponse","id":1,\
            "category":"PLASTIC","dayOfWeek":"%1$s","regionName":"%1$s"}""".formatted(STALE);

    @Autowired private RedisCacheManager cacheManager;
    @Autowired private StringRedisTemplate redis;
    @Autowired private RedisTemplate<String, Object> redisTemplate;
    @Autowired private TokenStore tokenStore;

    @BeforeEach
    void clearCaches() {
        for (String name : List.of(RedisConfig.CACHE_TRASH_ONE, RedisConfig.CACHE_TRASH_ALL, RedisConfig.CACHE_SCHEDULE)) {
            cache(name).clear();
        }
    }

    @AfterEach
    void deleteSeededOldEntries() {
        redis.delete(List.of(OLD_ONE_KEY, OLD_ALL_KEY, OLD_SCHEDULE_KEY));
    }

    @Test
    @DisplayName("trashDetailOne — 옛 형식 항목이 있어도 2회 모두 200, 새 데이터")
    void oldTrashDetailOneEntry() throws Exception {
        String body = assertOldEntryIgnored(RedisConfig.CACHE_TRASH_ONE, OLD_ONE_KEY, OLD_DETAIL, ONE_URL);

        assertThat((String) JsonPath.read(body, "$.category")).isEqualTo("PLASTIC");
        assertThat((String) JsonPath.read(body, "$.cityName")).isEqualTo("수원시");
    }

    @Test
    @DisplayName("trashDetailAll — 옛 형식 항목이 있어도 2회 모두 200, 새 데이터")
    void oldTrashDetailAllEntry() throws Exception {
        String body = assertOldEntryIgnored(RedisConfig.CACHE_TRASH_ALL, OLD_ALL_KEY, oldCacheList("java.util.ImmutableCollections$ListN", OLD_DETAIL), ALL_URL);

        List<String> cities = JsonPath.read(body, "$[*].cityName");
        assertThat(cities).isNotEmpty().containsOnly("수원시");
    }

    @Test
    @DisplayName("schedule — 옛 형식 항목이 있어도 2회 모두 200, 새 데이터")
    void oldScheduleEntry() throws Exception {
        String body = assertOldEntryIgnored(RedisConfig.CACHE_SCHEDULE, OLD_SCHEDULE_KEY, oldCacheList("java.util.ArrayList", OLD_SCHEDULE), SCHEDULE_URL);

        List<Object> items = JsonPath.read(body, "$");
        assertThat(items).hasSize(8); // seed: 지역당 카테고리 8종
    }

    @Test
    @DisplayName("모든 캐시(개별 TTL 설정·기본 설정)의 키에 버전이 붙고 캐시 이름은 그대로다")
    void everyCacheHasVersionedPrefix() {
        assertThat(cacheManager.getCacheNames()).contains("trashDetailOne", "trashDetailAll", "schedule");
        for (String name : List.of("trashDetailOne", "trashDetailAll", "schedule", "cacheWithDefaultConfig")) {
            RedisCache cache = cache(name);
            assertThat(cache.getName()).isEqualTo(name);
            assertThat(cache.getCacheConfiguration().getKeyPrefixFor(name))
                    .isEqualTo(name + "::" + RedisConfig.CACHE_KEY_VERSION + "::");
        }
    }

    @Test
    @DisplayName("캐시가 아닌 키(refresh·blacklist)는 캐시를 쓰고 비워도 이름·값·TTL 이 그대로다")
    void nonCacheKeysAreUntouched() throws Exception {
        long userId = 987_654_322L; // 테스트 전용 가상 userId. refresh 키는 지우지 않고 짧은 TTL 로 만료시킨다
        String refreshKey = "refresh:" + userId;
        String blacklistKey = "blacklist:cache-key-version-test";
        redisTemplate.opsForValue().set(refreshKey, "refresh-value", SEED_TTL);
        redisTemplate.opsForValue().set(blacklistKey, "logout", SEED_TTL);

        for (String url : List.of(ONE_URL, ALL_URL, SCHEDULE_URL)) {
            getOk(url);
            getOk(url);
        }
        clearCaches();

        assertThat(RedisKeys.refresh(userId)).isEqualTo(refreshKey);
        assertThat(redisTemplate.opsForValue().get(refreshKey)).isEqualTo("refresh-value");
        assertThat(redisTemplate.opsForValue().get(blacklistKey)).isEqualTo("logout");
        assertThat(redis.getExpire(refreshKey)).isBetween(1L, SEED_TTL.toSeconds());
        assertThat(redis.getExpire(blacklistKey)).isBetween(1L, SEED_TTL.toSeconds());
        assertThat(tokenStore.matchesRefresh(userId, "refresh-value")).isTrue();
        assertThat(tokenStore.isBlacklisted("cache-key-version-test")).isTrue();
    }

    /** 옛 항목을 넣고 같은 GET 을 2회 보내 miss → hit, 새 데이터, 옛 항목 보존을 확인하고 본문을 돌려준다. */
    private String assertOldEntryIgnored(String cacheName, String oldKey, String oldValue, String url) throws Exception {
        redis.opsForValue().set(oldKey, oldValue, SEED_TTL);
        RedisCache cache = cache(cacheName);
        long hits = cache.getStatistics().getHits();
        long misses = cache.getStatistics().getMisses();

        String first = getOk(url);
        assertThat(cache.getStatistics().getMisses()).as("1회차는 miss").isEqualTo(misses + 1);
        assertThat(first).doesNotContain(STALE);

        String second = getOk(url);
        assertThat(cache.getStatistics().getHits()).as("2회차는 hit").isEqualTo(hits + 1);
        assertThat(second).isEqualTo(first);

        assertThat(redis.opsForValue().get(oldKey)).as("옛 항목은 TTL 까지 그대로 남는다").isEqualTo(oldValue);
        return first;
    }

    private String getOk(String url) throws Exception {
        return mockMvc.perform(get(url)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String oldCacheList(String listType, String item) {
        return "{\"@class\":\"com.example.RecycleProject.DTO.CacheList\",\"items\":[\"" + listType + "\",[" + item + "]]}";
    }

    private RedisCache cache(String name) {
        return (RedisCache) cacheManager.getCache(name);
    }
}

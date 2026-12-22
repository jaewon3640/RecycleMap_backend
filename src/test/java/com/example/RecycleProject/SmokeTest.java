package com.example.RecycleProject;

import com.example.RecycleProject.common.config.RedisConfig;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 0-1 스모크 테스트 — 리팩토링(0단계 · M 단계) 전후로 주요 조회 엔드포인트의 응답 형태가 그대로인지 확인한다.
 * <p>
 * 캐시 경로는 같은 요청을 2회 보내 miss → hit 를 모두 거치게 한다.
 * (root-level List 캐시는 hit 때부터 500 이 났던 이력이 있다 — CLAUDE.md "코드 함정")
 * hit 여부는 RedisCacheManager 통계(enableStatistics)의 hit 카운트 증가로 확인한다.
 */
class SmokeTest extends BaseTest {

    private static final long SUWON_JANGAN = 1L; // seed: region_id 1 = 수원시 장안구 정자동

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void clearCaches() {
        // 이전 실행이 남긴 캐시 엔트리를 지워 첫 호출이 반드시 miss 가 되게 한다 (캐시별 clear, FLUSHALL 아님)
        for (String name : List.of(RedisConfig.CACHE_TRASH_ONE, RedisConfig.CACHE_TRASH_ALL, RedisConfig.CACHE_SCHEDULE)) {
            cache(name).clear();
        }
    }

    @Test
    @DisplayName("GET /api/regions — 지역 목록을 id·city·district·dong 형태로 반환한다")
    void regions() throws Exception {
        String body = body(mockMvc.perform(get("/api/regions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9))
                .andExpect(jsonPath("$[0].id").isNumber())
                .andExpect(jsonPath("$[0].district").exists())
                .andExpect(jsonPath("$[0].dong").exists())
                .andReturn());
        List<String> cities = JsonPath.read(body, "$[*].city");
        assertThat(cities).contains("수원시", "서울특별시");
    }

    @Test
    @DisplayName("GET /api/trash-detail/one-trash — 2회 호출 시 두 번째는 캐시 hit, 응답 동일")
    void trashDetailOne_cacheHit() throws Exception {
        String url = "/api/trash-detail/one-trash?regionId=" + SUWON_JANGAN + "&category=PLASTIC";

        String first = assertCacheMissThenHit(RedisConfig.CACHE_TRASH_ONE, url);

        assertThat((String) JsonPath.read(first, "$.category")).isEqualTo("PLASTIC");
        assertThat((String) JsonPath.read(first, "$.cityName")).isEqualTo("수원시");
        assertThat(cache(RedisConfig.CACHE_TRASH_ONE).get(SUWON_JANGAN + ":PLASTIC")).isNotNull();
    }

    @Test
    @DisplayName("GET /api/trash-detail/all-trash — CacheList 언랩 후 배열 응답, 2회째 캐시 hit")
    void trashDetailAll_cacheHit() throws Exception {
        String url = "/api/trash-detail/all-trash?regionId=" + SUWON_JANGAN + "&category=PLASTIC";

        String first = assertCacheMissThenHit(RedisConfig.CACHE_TRASH_ALL, url);

        List<String> categories = JsonPath.read(first, "$[*].category");
        assertThat(categories).isNotEmpty().containsOnly("PLASTIC");
        assertThat(cache(RedisConfig.CACHE_TRASH_ALL).get("all:" + SUWON_JANGAN + ":PLASTIC")).isNotNull();
    }

    @Test
    @DisplayName("GET /api/schedules/region/{id} — 지역 전체 일정 배열, 2회째 캐시 hit")
    void scheduleByRegion_cacheHit() throws Exception {
        String url = "/api/schedules/region/" + SUWON_JANGAN;

        String first = assertCacheMissThenHit(RedisConfig.CACHE_SCHEDULE, url);

        List<Object> items = JsonPath.read(first, "$");
        assertThat(items).hasSize(8); // seed: 지역당 카테고리 8종
        assertThat(cache(RedisConfig.CACHE_SCHEDULE).get(SUWON_JANGAN)).isNotNull();
    }

    @Test
    @DisplayName("GET /api/schedules/disposalOne — 지역·카테고리 단건 일정")
    void scheduleOne() throws Exception {
        mockMvc.perform(get("/api/schedules/disposalOne")
                        .param("regionId", String.valueOf(SUWON_JANGAN))
                        .param("category", "PLASTIC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("PLASTIC"));
    }

    @Test
    @DisplayName("GET /api/board — 페이지 목록(Page 형태)")
    void boardList() throws Exception {
        mockMvc.perform(get("/api/board").param("page", "0").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(5))
                .andExpect(jsonPath("$.content[0].title").exists())
                .andExpect(jsonPath("$.totalElements").isNumber());
    }

    @Test
    @DisplayName("GET /api/board/cursor — lastId 로 다음 페이지를 이어 받고, id 는 내림차순이며 겹치지 않는다")
    void boardCursor() throws Exception {
        String page1 = mockMvc.perform(get("/api/board/cursor").param("size", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Integer> ids1 = JsonPath.read(page1, "$[*].id");
        assertThat(ids1).isSortedAccordingTo((a, b) -> Integer.compare(b, a));

        int lastId = ids1.get(ids1.size() - 1);
        String page2 = mockMvc.perform(get("/api/board/cursor")
                        .param("lastId", String.valueOf(lastId)).param("size", "3"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Integer> ids2 = JsonPath.read(page2, "$[*].id");
        assertThat(ids2).isNotEmpty().allMatch(id -> id < lastId);
    }

    @Test
    @DisplayName("POST /api/auth/refresh — 로그인 때 받은 refresh 로 새 access 를 받는다, 위조 토큰은 401")
    void authRefresh() throws Exception {
        String email = "smoke-refresh@test.com";
        String pass = "password123!";
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + pass
                                + "\",\"passwordCheck\":\"" + pass + "\",\"nickname\":\"스모크\"}"))
                .andExpect(status().isOk());
        String login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + pass + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String refreshToken = JsonPath.read(login, "$.refreshToken");

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").value(refreshToken))
                .andExpect(jsonPath("$.nickname").value("스모크"));

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"not-a-jwt\"}"))
                .andExpect(status().isUnauthorized());
    }

    /** 같은 GET 을 2회 보내 1회차 miss·2회차 hit 와 두 응답의 동일성을 확인하고, 1회차 본문을 돌려준다. */
    private String assertCacheMissThenHit(String cacheName, String url) throws Exception {
        RedisCache cache = cache(cacheName);
        long hitsBefore = cache.getStatistics().getHits();
        long missesBefore = cache.getStatistics().getMisses();

        String first = body(mockMvc.perform(get(url)).andExpect(status().isOk()).andReturn());
        assertThat(cache.getStatistics().getMisses()).as("1회차는 miss").isEqualTo(missesBefore + 1);
        assertThat(cache.getStatistics().getHits()).as("1회차는 hit 아님").isEqualTo(hitsBefore);

        String second = body(mockMvc.perform(get(url)).andExpect(status().isOk()).andReturn());
        assertThat(cache.getStatistics().getHits()).as("2회차는 캐시 hit").isEqualTo(hitsBefore + 1);
        assertThat(second).as("hit 응답이 miss 응답과 같아야 한다(역직렬화 round-trip)").isEqualTo(first);
        return first;
    }

    private RedisCache cache(String name) {
        Cache cache = cacheManager.getCache(name);
        assertThat(cache).isInstanceOf(RedisCache.class);
        return (RedisCache) cache;
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}

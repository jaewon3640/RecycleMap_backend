package com.example.RecycleProject;

import com.example.RecycleProject.auth.internal.jwt.RefreshLock;
import com.example.RecycleProject.auth.internal.constants.RedisKeys;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 0-2 refresh 락 소유자 검증 (refactoring.md 9).
 * 동시 요청 스레드가 가입한 유저를 볼 수 있어야 하므로 BaseTest(@Transactional)를 쓰지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RefreshLockTest {

    private static final long USER_ID = 987_654_321L; // 락 단위 테스트 전용 가상 userId

    @Autowired private MockMvc mockMvc;
    @Autowired private RefreshLock refreshLock;
    @Autowired private StringRedisTemplate redis;

    @AfterEach
    void cleanUp() {
        redis.delete(RedisKeys.refreshLock(USER_ID));
    }

    @Test
    @DisplayName("락이 만료돼 다른 요청이 다시 잡은 뒤, 늦게 끝난 요청의 해제는 남의 락을 지우지 않는다")
    void unlockDoesNotDeleteOthersLock() {
        String tokenA = refreshLock.tryLock(USER_ID).orElseThrow();
        assertThat(refreshLock.tryLock(USER_ID)).as("A 가 잡고 있는 동안은 획득 불가").isEmpty();

        // A 의 작업이 TTL 을 넘겨 락이 만료된 상황을 재현
        redis.delete(RedisKeys.refreshLock(USER_ID));
        String tokenB = refreshLock.tryLock(USER_ID).orElseThrow();

        assertThat(refreshLock.unlock(USER_ID, tokenA)).as("A 의 해제는 실패해야 한다").isFalse();
        assertThat(redis.opsForValue().get(RedisKeys.refreshLock(USER_ID))).as("B 의 락은 남아 있다").isEqualTo(tokenB);

        assertThat(refreshLock.unlock(USER_ID, tokenB)).isTrue();
        assertThat(redis.hasKey(RedisKeys.refreshLock(USER_ID))).isFalse();
    }

    @Test
    @DisplayName("락 값은 요청마다 다른 UUID 이고 TTL 이 걸려 있다")
    void lockValueIsUuidWithTtl() {
        String token = refreshLock.tryLock(USER_ID).orElseThrow();
        assertThat(UUID.fromString(token)).isNotNull();
        Long ttl = redis.getExpire(RedisKeys.refreshLock(USER_ID));
        assertThat(ttl).isBetween(1L, 10L);
        refreshLock.unlock(USER_ID, token);
    }

    @Test
    @DisplayName("다른 요청이 락을 잡고 있으면 refresh 는 409, 그 락은 그대로 남는다")
    void refreshWhileLockedReturns409() throws Exception {
        Login login = signupAndLogin();
        String othersToken = refreshLock.tryLock(login.userId).orElseThrow();
        try {
            mockMvc.perform(post("/api/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(refreshBody(login.refreshToken)))
                    .andExpect(status().isConflict());
            assertThat(redis.opsForValue().get(RedisKeys.refreshLock(login.userId))).isEqualTo(othersToken);
        } finally {
            refreshLock.unlock(login.userId, othersToken);
        }
    }

    @Test
    @DisplayName("같은 refresh 로 동시 10건 — 응답은 200 또는 409 뿐, 1건 이상 성공, 끝나면 락이 남지 않는다")
    void concurrentRefresh() throws Exception {
        Login login = signupAndLogin();
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/auth/refresh")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(refreshBody(login.refreshToken)))
                            .andReturn().getResponse().getStatus();
                }));
            }
            ready.await();
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : results) statuses.add(f.get());

            assertThat(statuses).allMatch(s -> s == 200 || s == 409);
            assertThat(statuses).contains(200);
            assertThat(redis.hasKey(RedisKeys.refreshLock(login.userId))).as("모든 요청이 끝나면 락 해제").isFalse();
        } finally {
            pool.shutdownNow();
        }
    }

    private record Login(Long userId, String refreshToken) {}

    private Login signupAndLogin() throws Exception {
        String email = "lock-" + UUID.randomUUID() + "@test.com";
        String pass = "password123!";
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + pass
                                + "\",\"passwordCheck\":\"" + pass + "\",\"nickname\":\"락\"}"))
                .andExpect(status().isOk());
        String body = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + pass + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String accessToken = JsonPath.read(body, "$.accessToken");
        String me = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/auth/me")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Number id = JsonPath.read(me, "$.id");
        return new Login(id.longValue(), JsonPath.read(body, "$.refreshToken"));
    }

    private static String refreshBody(String refreshToken) {
        return "{\"refreshToken\":\"" + refreshToken + "\"}";
    }
}

package com.example.RecycleProject;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import com.example.RecycleProject.scale.internal.dto.ScaleDTO;
import com.example.RecycleProject.scale.internal.service.PendingReadingService;
import com.example.RecycleProject.scale.internal.service.ReadingReceiver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.example.RecycleProject.ScaleFixture.DAY;
import static org.assertj.core.api.Assertions.assertThat;

/** 동시 수신 · 동시 수동 매칭 · 롤백. 실제 커밋이 필요해 롤백을 쓰지 않고, 만든 행만 끝에 지운다. */
@SpringBootTest
class ScaleConcurrencyTest {

    @Autowired private ReadingReceiver receiver;
    @Autowired private PendingReadingService pendingService;
    @Autowired private JdbcTemplate jdbc;
    private ScaleFixture f;
    private AuthenticatedActor admin;

    @BeforeEach
    void setUp() {
        f = new ScaleFixture(jdbc);
        admin = new AuthenticatedActor(jdbc.queryForObject("SELECT user_id FROM `user` WHERE email = 'admin@recycle.com'", Long.class), Role.ADMIN, null);
    }

    @AfterEach
    void cleanUp() {
        f.cleanUp();
    }

    @RepeatedTest(5)
    @DisplayName("같은 메시지 8개 동시: MATCHED 1 · DUPLICATE_IGNORED 7, 계근 1건")
    void sameMessage() throws Exception {
        long m = f.loaded(1000);
        List<Object> results = race(IntStream.range(0, 8).<Callable<Object>>mapToObj(i -> () -> receive("same")).toList());
        assertThat(results).filteredOn(r -> r == ReadingResult.MATCHED).hasSize(1);
        assertThat(results).filteredOn(r -> r == ReadingResult.DUPLICATE_IGNORED).hasSize(7);
        assertThat(f.weighings(m)).isEqualTo(1);
        assertThat(f.history(m, "TRANSITION")).isEqualTo(1);
        assertThat(f.results(f.id("same"))).hasSize(8);
    }

    @RepeatedTest(5)
    @DisplayName("같은 트럭의 다른 메시지 4개 동시: MATCHED 1 · 나머지는 다시 처리해 LATE_IGNORED, 계근은 인계서마다 1건")
    void differentMessages() throws Exception {
        long m1 = f.manifest("IN_TRANSIT", 600), m2 = f.manifest("IN_TRANSIT", 400);
        f.dispatch(f.vehicle, DAY, "CONFIRMED", m2, m1);
        List<Object> results = race(IntStream.range(0, 4).<Callable<Object>>mapToObj(i -> () -> receive("m" + i)).toList());
        assertThat(results).filteredOn(r -> r == ReadingResult.MATCHED).hasSize(1);
        assertThat(results).filteredOn(r -> r == ReadingResult.LATE_IGNORED).hasSize(3);
        for (long m : List.of(m1, m2)) {
            assertThat(f.weighings(m)).isEqualTo(1);
            assertThat(f.history(m, "TRANSITION")).isEqualTo(1);
            assertThat(f.history(m, "WARNING")).isEqualTo(3);
        }
    }

    @RepeatedTest(3)
    @DisplayName("같은 보류 건을 두 명이 동시에 다른 인계서로 매칭: 1 성공 · 1 × 409 ALREADY_RESOLVED, 계근 1건")
    void resolveTwice() throws Exception {
        receive("p"); // 배차 없음 → NO_CANDIDATE
        long m1 = f.manifest("IN_TRANSIT", 100), m2 = f.manifest("IN_TRANSIT", 100);
        long pending = f.pendingId(f.id("p"));
        List<Object> results = race(List.of(() -> resolve(pending, m1), () -> resolve(pending, m2)));
        assertThat(results).filteredOn(r -> r instanceof List).hasSize(1);
        assertThat(results).filteredOn(r -> r == ErrorCode.ALREADY_RESOLVED).hasSize(1);
        assertThat(f.weighings(m1) + f.weighings(m2)).isEqualTo(1);
    }

    @Test
    @DisplayName("수동 매칭 여러 건 중 하나가 409: 보류 상태 · 다른 인계서 · 이력까지 모두 되돌린다")
    void resolveAllOrNothing() {
        receive("p");
        long ok = f.manifest("IN_TRANSIT", 100), assigned = f.manifest("ASSIGNED", 100);
        long pending = f.pendingId(f.id("p"));
        assertThat(code(() -> pendingService.resolve(pending, new ScaleDTO.ResolveRequest(List.of(ok, assigned), null, null), admin)))
                .isEqualTo(ErrorCode.ILLEGAL_TRANSITION);
        assertThat(f.status(ok)).isEqualTo("IN_TRANSIT");
        assertThat(f.weighings(ok) + f.history(ok, "TRANSITION")).isZero();
        assertThat(f.count("pending_reading", "pending_id = ? AND status = 'PENDING' AND resolved_by IS NULL", pending)).isEqualTo(1);
        assertThat(f.count("pending_reading_resolution", "pending_id = ?", pending)).isZero();
    }

    private Object resolve(long pendingId, long manifestId) {
        return pendingService.resolve(pendingId, new ScaleDTO.ResolveRequest(List.of(manifestId), null, null), admin);
    }

    private ReadingResult receive(String name) {
        return receiver.receive(f.topic(), f.body(f.id(name), 11000, 10000));
    }

    private static Object code(Callable<Object> task) {
        try {
            return task.call();
        } catch (BusinessException e) {
            return e.getErrorCode();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** 모두 장벽에서 동시에 출발시킨다. */
    private static List<Object> race(List<Callable<Object>> tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.size());
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return code(task);
                }));
            }
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}

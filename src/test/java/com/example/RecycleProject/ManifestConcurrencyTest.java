package com.example.RecycleProject;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.internal.dto.ManifestDTO;
import com.example.RecycleProject.manifest.internal.service.ManifestService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 동시 전이 (경합 사례 #1): 같은 version 을 본 두 요청이 동시에 오면 하나만 성공하고 하나는 409 CONCURRENT_MODIFICATION.
 * 실제 커밋이 필요하므로 @Transactional 롤백을 쓰지 않는다. 이 테스트가 만든 인계서 행만 끝에 지운다.
 */
@SpringBootTest
class ManifestConcurrencyTest {

    @Autowired private ManifestService manifestService;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private AuthenticatedActor emitter, transporter, processor, admin;
    private long processorCo, transporterCo, wasteTypeId;
    private final List<Long> created = new ArrayList<>();

    @BeforeEach
    void setUp() {
        emitter = actor("emitter@recycle.com");
        transporter = actor("transporter@recycle.com");
        processor = actor("processor@recycle.com");
        admin = actor("admin@recycle.com");
        processorCo = processor.companyId();
        transporterCo = transporter.companyId();
        wasteTypeId = jdbc.queryForObject("SELECT waste_type_id FROM waste_type WHERE code = '51-01'", Long.class);
    }

    @AfterEach
    void cleanUp() {
        for (Long id : created) {
            jdbc.update("DELETE FROM manifest_history WHERE manifest_id = ?", id);
            jdbc.update("DELETE FROM weighing WHERE manifest_id = ?", id);
            jdbc.update("DELETE FROM manifest WHERE manifest_id = ?", id);
        }
    }

    @RepeatedTest(5)
    @DisplayName("운반자 인수 vs 배출자 취소 동시 요청 (같은 version): 1 성공 · 1 × 409 CONCURRENT_MODIFICATION, 이력 = 전이 수")
    void takeOverVersusCancel() throws Exception {
        long id = assigned();

        List<Object> results = race(
                () -> manifestService.transit(id, new ManifestDTO.TransitionRequest(ManifestStatus.IN_TRANSIT, null, null, 1L), transporter),
                () -> manifestService.transit(id, new ManifestDTO.TransitionRequest(ManifestStatus.CANCELLED, null, null, 1L), emitter));

        assertThat(results).filteredOn(r -> r instanceof ManifestDTO.Detail).hasSize(1);
        assertThat(results).filteredOn(r -> r == ErrorCode.CONCURRENT_MODIFICATION).hasSize(1);

        ManifestDTO.Detail winner = (ManifestDTO.Detail) results.stream().filter(r -> r instanceof ManifestDTO.Detail).findFirst().orElseThrow();
        ManifestDTO.Detail now = manifestService.detail(id, admin);
        assertThat(now.status()).isEqualTo(winner.status());
        assertThat(now.version()).isEqualTo(2L);
        // 생성 · 배차 · 승자 전이 = 3. 패자의 이력은 같은 트랜잭션이라 함께 롤백됐다
        assertThat(historyRows(id)).isEqualTo(3);
        assertThat(now.history()).hasSize(3);
    }

    @RepeatedTest(3)
    @DisplayName("같은 인계서 동시 수기 계근 2건: 1 성공 · 1 × 409, 계근 행 1개, 이력 = 전이 수")
    void concurrentWeighing() throws Exception {
        long id = assigned();
        manifestService.transit(id, new ManifestDTO.TransitionRequest(ManifestStatus.IN_TRANSIT, null, null, 1L), transporter);

        ManifestDTO.WeighingRequest request = new ManifestDTO.WeighingRequest(new BigDecimal("20.0"), new BigDecimal("10.0"), null, 2L);
        List<Object> results = race(
                () -> manifestService.weigh(id, request, processor),
                () -> manifestService.weigh(id, request, processor));

        assertThat(results).filteredOn(r -> r instanceof ManifestDTO.Detail).hasSize(1);
        assertThat(results).filteredOn(r -> r == ErrorCode.CONCURRENT_MODIFICATION || r == ErrorCode.ALREADY_WEIGHED).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM weighing WHERE manifest_id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(historyRows(id)).isEqualTo(4); // 생성 · 배차 · 인수 · 입고
    }

    /** 두 작업을 장벽에서 동시에 출발시킨다. 결과는 성공 응답 또는 BusinessException 의 ErrorCode. */
    private List<Object> race(Callable<Object> a, Callable<Object> b) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : List.of(a, b)) {
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        return task.call();
                    } catch (BusinessException e) {
                        return e.getErrorCode();
                    }
                }));
            }
            List<Object> results = new ArrayList<>();
            for (Future<Object> f : futures) results.add(f.get(30, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 생성(v0) → 배차(v1) */
    private long assigned() {
        ManifestDTO.Detail detail = manifestService.create(
                new ManifestDTO.CreateRequest(wasteTypeId, new BigDecimal("1200.0"), processorCo, "동시성 테스트"), emitter);
        created.add(detail.id());
        manifestService.transit(detail.id(), new ManifestDTO.TransitionRequest(ManifestStatus.ASSIGNED, null, transporterCo, 0L), admin);
        return detail.id();
    }

    private int historyRows(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM manifest_history WHERE manifest_id = ?", Integer.class, id);
    }

    private AuthenticatedActor actor(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return new AuthenticatedActor(user.getId(), user.getRole(), user.getCompanyId());
    }
}

package com.example.RecycleProject;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO.ClaimRequest;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO.ClaimView;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO.MemoRequest;
import com.example.RecycleProject.discrepancy.internal.service.ClaimService;
import com.example.RecycleProject.discrepancy.internal.service.DiscrepancyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/** 클레임 경합 (계약 §4, §4b-4): 돈이 두 번 움직이지 않는지 본다. 실제 커밋이 필요해서 롤백 테스트가 아니다. */
@SpringBootTest
@AutoConfigureMockMvc // BaseTest 와 같은 컨텍스트를 다시 쓴다
class ClaimConcurrencyTest {

    private static final int THREADS = 6;

    @Autowired private ClaimService claimService;
    @Autowired private DiscrepancyService discrepancyService;
    @Autowired private JdbcTemplate jdbc;

    private SettlementFixture fx;
    private long emitter, fixed, rule1;
    private AuthenticatedActor staff, admin;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        emitter = fx.company("EMITTER");
        fx.price("EMITTER", 1000, LocalDate.of(2001, 1, 1));
        long manifest = fx.weighed(emitter, fx.company("TRANSPORTER"), fx.company("PROCESSOR"), 1000, 1200, LocalDateTime.of(2001, 3, 15, 12, 0), "PROCESSED");
        fx.ledger(emitter, "CHARGE", 1200, "2001-03");
        jdbc.update("UPDATE settlement_ledger SET manifest_id = ? WHERE company_id = ?", manifest, emitter);
        fixed = fx.discrepancy(manifest, "FIXED");
        rule1 = fx.discrepancy(manifest, "SPC_RULE1");
        staff = new AuthenticatedActor(fx.staff("EMITTER_STAFF", emitter), Role.EMITTER_STAFF, emitter);
        admin = new AuthenticatedActor(jdbc.queryForObject("SELECT user_id FROM `user` WHERE email = 'admin@recycle.com'", Long.class), Role.ADMIN, null);
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    @RepeatedTest(5)
    @DisplayName("동시 수락 6개: 정확히 1개만 성공, 나머지는 409, ADJUST 원장은 1건이고 스냅샷 = 원장 합")
    void concurrentAccept() throws Exception {
        long claim = claimService.create(claimOf(fixed), staff).id();
        List<Object> results = race(i -> () -> claimService.accept(claim, null, admin));
        assertOneWinner(results);
        assertThat(fx.ledgerRows(emitter)).isEqualTo(2);
        assertThat(fx.ledgerSum(emitter)).isEqualTo(1000).isEqualTo(fx.snapshot(emitter));
        assertThat(List.of(fixed, rule1)).extracting(fx::discrepancyStatus).containsOnly("RESOLVED");
    }

    @RepeatedTest(5)
    @DisplayName("수락과 거절이 동시에: 하나만 이기고, 거절이 이기면 원장 · 멱등 기록이 남지 않는다")
    void acceptVersusReject() throws Exception {
        long claim = claimService.create(claimOf(fixed), staff).id();
        List<Object> results = race(i -> () -> i % 2 == 0 ? claimService.accept(claim, null, admin) : claimService.reject(claim, new MemoRequest("거절"), admin));
        ClaimView winner = assertOneWinner(results);
        boolean accepted = winner.adjustLedgerId() != null;
        assertThat(fx.ledgerRows(emitter)).isEqualTo(accepted ? 2 : 1);
        assertThat(fx.snapshot(emitter)).isEqualTo(fx.ledgerSum(emitter));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record WHERE idempotency_key = ?", Integer.class, "claim-" + claim)).isEqualTo(accepted ? 1 : 0);
        assertThat(fx.discrepancyStatus(fixed)).isEqualTo(accepted ? "RESOLVED" : "OPEN");
    }

    @RepeatedTest(5)
    @DisplayName("같은 인계서의 두 행에 동시에 클레임 6개: 1건만 만들어지고 나머지는 409 CLAIM_EXISTS")
    void concurrentCreate() throws Exception {
        List<Object> results = race(i -> () -> claimService.create(claimOf(i % 2 == 0 ? fixed : rule1), staff));
        assertThat(results).filteredOn(r -> r instanceof ClaimView).hasSize(1);
        assertThat(results).filteredOn(r -> r == ErrorCode.CLAIM_EXISTS).hasSize(THREADS - 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM claim WHERE generator_id = ?", Integer.class, emitter)).isEqualTo(1);
    }

    @RepeatedTest(5)
    @DisplayName("같은 불일치에 클레임과 dismiss 가 동시에: 하나만 성공한다")
    void claimVersusDismiss() throws Exception {
        List<Object> results = race(i -> () -> i % 2 == 0 ? claimService.create(claimOf(fixed), staff) : discrepancyService.dismiss(fixed, new MemoRequest("닫음"), admin));
        List<Object> winners = results.stream().filter(r -> !(r instanceof ErrorCode)).toList();
        assertThat(winners).hasSize(1);
        assertThat(fx.discrepancyStatus(fixed)).isEqualTo(winners.get(0) instanceof ClaimView ? "CLAIMED" : "DISMISSED");
        assertThat(results).filteredOn(ErrorCode.class::isInstance).allMatch(e -> e == ErrorCode.CLAIM_EXISTS || e == ErrorCode.INVALID_DISCREPANCY_STATUS);
    }

    /** 결정은 한 번만. 진 쪽은 version 충돌(CONCURRENT_MODIFICATION)이거나, 이긴 쪽이 끝난 뒤에 읽었으면 INVALID_CLAIM_STATUS. */
    private static ClaimView assertOneWinner(List<Object> results) {
        List<ClaimView> winners = results.stream().filter(ClaimView.class::isInstance).map(ClaimView.class::cast).toList();
        assertThat(winners).hasSize(1);
        assertThat(results).filteredOn(ErrorCode.class::isInstance).hasSize(THREADS - 1)
                .allMatch(e -> e == ErrorCode.CONCURRENT_MODIFICATION || e == ErrorCode.INVALID_CLAIM_STATUS);
        return winners.get(0);
    }

    private static ClaimRequest claimOf(long discrepancyId) {
        return new DiscrepancyDTO.ClaimRequest(discrepancyId, new BigDecimal("1000"), "다시 재 주세요");
    }

    /** THREADS 개를 장벽에서 동시에 출발시킨다. 결과는 응답 또는 ErrorCode (version 충돌은 GlobalExceptionHandler 와 같은 코드로 바꾼다). */
    private static List<Object> race(IntFunction<Callable<Object>> task) throws Exception {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Callable<Object> call = task.apply(i);
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        return call.call();
                    } catch (BusinessException e) {
                        return e.getErrorCode();
                    } catch (OptimisticLockingFailureException e) {
                        return ErrorCode.CONCURRENT_MODIFICATION;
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
}

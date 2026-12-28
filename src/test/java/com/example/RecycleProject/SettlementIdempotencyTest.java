package com.example.RecycleProject;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.MoneyItem;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.MoneyRequest;
import com.example.RecycleProject.settlement.internal.service.MoneyService;
import com.example.RecycleProject.settlement.internal.service.MoneyService.Outcome;
import com.example.RecycleProject.settlement.internal.service.ReconcileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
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
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 지급의 멱등성과 경합 (계약 §2, §2b-1). 실제 커밋이 필요해서 롤백 테스트가 아니다: 만든 행은 끝에 지운다. */
@SpringBootTest
@AutoConfigureMockMvc // BaseTest 와 같은 컨텍스트를 다시 쓴다
class SettlementIdempotencyTest {

    private static final String PERIOD = "2001-02";
    private static final int THREADS = 8;

    @Autowired private MoneyService moneyService;
    @Autowired private ReconcileService reconcileService;
    @Autowired private JdbcTemplate jdbc;

    private SettlementFixture fx;
    private long transporter, processor;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        transporter = fx.company("TRANSPORTER");
        processor = fx.company("PROCESSOR");
        fx.ledger(transporter, "PAYABLE", -1000, "2001-01");
        fx.ledger(processor, "PAYABLE", -1000, "2001-01");
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    @RepeatedTest(5)
    @DisplayName("같은 키 · 같은 본문 8개 동시: 모두 같은 ledgerIds, replayed = false 는 1개, 원장은 1건만 늘어난다")
    void sameKeySameBody() throws Exception {
        String key = fx.key("same");
        List<Object> results = race(i -> () -> moneyService.pay(PERIOD, key, pay(transporter, 300)));

        List<Outcome> outcomes = results.stream().map(Outcome.class::cast).toList();
        assertThat(outcomes).extracting(o -> o.body().ledgerIds()).containsOnly(outcomes.get(0).body().ledgerIds());
        assertThat(outcomes).filteredOn(o -> !o.body().replayed()).hasSize(1);
        assertThat(fx.ledgerRows(transporter)).isEqualTo(2);
        assertThat(fx.snapshot(transporter)).isEqualTo(-700).isEqualTo(fx.ledgerSum(transporter));
    }

    @RepeatedTest(5)
    @DisplayName("같은 키 · 다른 회사(잠그는 행이 다름) 동시: 한 본문만 성공하고 다른 본문은 409 IDEMPOTENCY_KEY_REUSED")
    void sameKeyDifferentCompany() throws Exception {
        String key = fx.key("diff");
        List<Object> results = race(i -> () -> moneyService.pay(PERIOD, key, pay(i % 2 == 0 ? transporter : processor, 300)));

        assertThat(results).filteredOn(r -> r instanceof Outcome o && !o.body().replayed()).hasSize(1);
        assertThat(results).filteredOn(r -> r == ErrorCode.IDEMPOTENCY_KEY_REUSED).hasSize(THREADS / 2);
        assertThat(fx.ledgerRows(transporter) + fx.ledgerRows(processor)).isEqualTo(3); // 처음 2행 + 지급 1행
    }

    @RepeatedTest(5)
    @DisplayName("다른 키로 300원씩 8개 동시, 줄 돈 1000원: 정확히 3개만 성공하고 나머지는 409 OVERPAYMENT")
    void neverOverpays() throws Exception {
        List<Object> results = race(i -> () -> moneyService.pay(PERIOD, fx.key("k" + i), pay(transporter, 300)));

        assertThat(results).filteredOn(r -> r instanceof Outcome).hasSize(3);
        assertThat(results).filteredOn(r -> r == ErrorCode.OVERPAYMENT).hasSize(THREADS - 3);
        assertThat(fx.ledgerSum(transporter)).isEqualTo(-100);
        assertThat(fx.snapshot(transporter)).isEqualTo(-100);
    }

    @RepeatedTest(3)
    @DisplayName("두 회사를 반대 순서로 적은 요청이 동시에 와도 교착 없이 모두 성공하고, 도중에 돈 대사는 불일치를 만들지 않는다")
    void oppositeOrderAndReconcile() throws Exception {
        List<Object> results = race(i -> () -> {
            if (i == 0) return reconcileService.reconcile();
            List<MoneyItem> items = new ArrayList<>(List.of(item(transporter, 10), item(processor, 10)));
            if (i % 2 == 0) java.util.Collections.reverse(items);
            return moneyService.pay(PERIOD, fx.key("r" + i), new MoneyRequest(items));
        });
        assertThat(results).filteredOn(r -> r instanceof Outcome).hasSize(THREADS - 1);
        for (long company : List.of(transporter, processor)) {
            assertThat(fx.ledgerSum(company)).isEqualTo(-1000 + 10 * (THREADS - 1));
            assertThat(fx.snapshot(company)).isEqualTo(fx.ledgerSum(company));
        }
    }

    @Test
    @DisplayName("실패(OVERPAYMENT)는 멱등 기록도 원장도 남기지 않는다: 금액을 고쳐 같은 키로 다시 보내면 처리된다")
    void failureIsNotRecorded() {
        String key = fx.key("retry");
        assertThatThrownBy(() -> moneyService.pay(PERIOD, key, new MoneyRequest(List.of(item(processor, 10), item(transporter, 1001)))))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.OVERPAYMENT));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record WHERE idempotency_key = ?", Integer.class, key)).isZero();
        assertThat(fx.ledgerRows(processor)).isEqualTo(1); // 함께 보낸 다른 회사 지급도 롤백

        Outcome fixed = moneyService.pay(PERIOD, key, pay(transporter, 1000));
        assertThat(fixed.body().replayed()).isFalse();
        assertThat(fx.snapshot(transporter)).isZero();
    }

    /** THREADS 개를 장벽에서 동시에 출발시킨다. 결과는 응답 또는 BusinessException 의 ErrorCode. */
    private List<Object> race(IntFunction<Callable<Object>> task) throws Exception {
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

    private static MoneyRequest pay(long companyId, long amount) {
        return new MoneyRequest(List.of(item(companyId, amount)));
    }

    private static MoneyItem item(long companyId, long amount) {
        return new MoneyItem(companyId, BigDecimal.valueOf(amount), null);
    }
}

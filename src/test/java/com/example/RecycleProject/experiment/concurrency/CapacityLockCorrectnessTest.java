package com.example.RecycleProject.experiment.concurrency;

import com.example.RecycleProject.experiment.concurrency.CapacityRace.Round;
import com.example.RecycleProject.experiment.concurrency.CapacityStrategies.Strategy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 경합 실험 3안의 정확성 (일반 테스트에 포함, 한 라운드씩만): 용량 500kg 에 100 스레드가 동시에 10kg 씩 → 정확히 50 성공, DB 500.0, 과적 · 갱신 손실 없음.
 * 시간 측정 · 락 없음 재현은 느리고 결과가 매번 달라서 {@link ConcurrencyExperiment} (./gradlew concurrency) 에만 있다.
 */
@SpringBootTest
class CapacityLockCorrectnessTest {

    private static final BigDecimal CAPACITY = new BigDecimal("500.0");
    private static final BigDecimal KG = new BigDecimal("10.0");

    @Autowired private TransactionTemplate tx;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CapacitySlotRepository repo;

    private CapacityRace race;

    @BeforeEach
    void setUp() {
        race = new CapacityRace(jdbc);
    }

    @AfterEach
    void cleanUp() {
        race.cleanUp();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {0, 1, 2})
    @DisplayName("비관적 락 · @Version 재시도 · 원자 UPDATE: 100 × 10kg 동시 → 50 성공, 500.0kg, 과적 없음")
    void noOverload(int index) throws Exception {
        Strategy strategy = CapacityStrategies.safe(tx, repo).get(index);

        Round r = race.run(strategy, CAPACITY, 100, KG);

        assertThat(r.errors()).as("예외 없이 끝남").isZero();
        assertThat(r.successes()).as(strategy.name() + " 성공 수").isEqualTo(50);
        assertThat(r.finalAssignedKg()).isEqualByComparingTo("500.0");
        assertThat(r.overloaded()).isFalse();
        assertThat(r.lostUpdate()).isFalse();
        assertThat(r.samples()).noneMatch(s -> s.outcome().gaveUp());
    }
}

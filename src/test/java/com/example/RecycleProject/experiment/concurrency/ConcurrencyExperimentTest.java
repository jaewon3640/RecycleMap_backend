package com.example.RecycleProject.experiment.concurrency;

import com.example.RecycleProject.experiment.concurrency.CapacityRace.Round;
import com.example.RecycleProject.experiment.concurrency.CapacityRace.Sample;
import com.example.RecycleProject.experiment.concurrency.CapacityStrategies.Strategy;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * W4 2-1 경합 실험 (docs/w4-concurrency.md). ./gradlew concurrency 로만 돈다 (태그 concurrency, 일반 test 에서 빠짐).
 * 시나리오: 용량 500kg 차량 하나에 100 스레드가 동시에 10kg 씩 차감 요청 (수요 1000kg, 정답 = 50 성공 · 500.0kg).
 * 안마다 워밍업 2 라운드 뒤 10 라운드, 라운드마다 새 배차 행. 4안을 라운드 안에서 번갈아 돌려 시간대 차이를 고르게 한다.
 * 결과 표: build/concurrency/w4-concurrency-table.md
 */
@SpringBootTest
@Tag("concurrency")
class ConcurrencyExperimentTest {

    private static final BigDecimal CAPACITY = new BigDecimal("500.0");
    private static final BigDecimal KG = new BigDecimal("10.0");
    private static final int THREADS = 100;
    private static final int WARMUP = 2;
    private static final int ROUNDS = 10;

    @Autowired private TransactionTemplate tx;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CapacitySlotRepository repo;
    @Autowired private DataSource dataSource;

    private CapacityRace race;

    @BeforeEach
    void setUp() {
        race = new CapacityRace(jdbc);
    }

    @AfterEach
    void cleanUp() {
        race.cleanUp();
    }

    @Test
    @DisplayName("락 없음은 과적이 재현되고, 3안은 매 라운드 정확히 50 성공 · 500.0kg")
    void compare() throws Exception {
        List<Strategy> strategies = CapacityStrategies.all(tx, jdbc, repo);
        Map<String, List<Round>> results = new LinkedHashMap<>();
        for (Strategy s : strategies) results.put(s.name(), new ArrayList<>());

        for (int r = 0; r < WARMUP + ROUNDS; r++) {
            for (Strategy s : strategies) {
                Round round = race.run(s, CAPACITY, THREADS, KG);
                if (r >= WARMUP) results.get(s.name()).add(round);
            }
            race.cleanUp();
        }

        String table = table(results);
        System.out.println(table);
        Path out = Path.of("build", "concurrency", "w4-concurrency-table.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, table, StandardCharsets.UTF_8);

        List<Round> noLock = results.get("락 없음");
        assertThat(noLock).as("락 없음: 과적이 한 번 이상 재현").anyMatch(Round::overloaded);
        for (String name : List.of("비관적 락", "@Version + 재시도", "원자 UPDATE")) {
            for (Round round : results.get(name)) {
                assertThat(round.errors()).as(name + " 예외").isZero();
                assertThat(round.successes()).as(name + " 성공 수").isEqualTo(50);
                assertThat(round.finalAssignedKg()).as(name + " 최종 kg").isEqualByComparingTo("500.0");
            }
        }
    }

    private String table(Map<String, List<Round>> results) {
        StringBuilder sb = new StringBuilder();
        sb.append("# W4 경합 실험 결과 (자동 생성)\n\n");
        sb.append(String.format(Locale.ROOT, "용량 %s kg · %d 스레드 × %s kg 동시 · 안마다 워밍업 %d + 측정 %d 라운드 · %s\n\n",
                CAPACITY.toPlainString(), THREADS, KG.toPlainString(), WARMUP, ROUNDS, environment()));
        sb.append("| 안 | 과적 라운드 | 성공 수 (최소~최대) | DB 최종 kg (최소~최대) | 갱신 손실 라운드 | 예외 | TPS (중앙값) | p50 ms | p95 ms | 최대 ms | 재시도 합계 (요청당 최대) | 포기 | 락 대기 p95 ms |\n");
        sb.append("|---|---:|---|---|---:|---:|---:|---:|---:|---:|---|---:|---:|\n");
        for (Map.Entry<String, List<Round>> e : results.entrySet()) {
            List<Round> rounds = e.getValue();
            List<Sample> all = rounds.stream().flatMap(r -> r.samples().stream()).toList();
            long[] lat = all.stream().mapToLong(Sample::latencyNanos).sorted().toArray();
            long[] wait = all.stream().filter(s -> s.outcome() != null).mapToLong(s -> s.outcome().waitNanos()).sorted().toArray();
            double[] tps = rounds.stream().mapToDouble(r -> r.requests() / (r.wallNanos() / 1e9)).sorted().toArray();
            int retries = all.stream().filter(s -> s.outcome() != null).mapToInt(s -> s.outcome().retries()).sum();
            int maxRetry = all.stream().filter(s -> s.outcome() != null).mapToInt(s -> s.outcome().retries()).max().orElse(0);
            long gaveUp = all.stream().filter(s -> s.outcome() != null && s.outcome().gaveUp()).count();
            long errors = rounds.stream().mapToLong(Round::errors).sum();
            int minOk = rounds.stream().mapToInt(Round::successes).min().orElse(0);
            int maxOk = rounds.stream().mapToInt(Round::successes).max().orElse(0);
            BigDecimal minKg = rounds.stream().map(Round::finalAssignedKg).min(BigDecimal::compareTo).orElseThrow();
            BigDecimal maxKg = rounds.stream().map(Round::finalAssignedKg).max(BigDecimal::compareTo).orElseThrow();
            boolean waits = Arrays.stream(wait).anyMatch(w -> w > 0);
            sb.append(String.format(Locale.ROOT, "| %s | %d/%d | %d~%d | %s~%s | %d/%d | %d | %.0f | %.1f | %.1f | %.1f | %d (%d) | %d | %s |\n",
                    e.getKey(),
                    rounds.stream().filter(Round::overloaded).count(), rounds.size(),
                    minOk, maxOk, minKg.toPlainString(), maxKg.toPlainString(),
                    rounds.stream().filter(Round::lostUpdate).count(), rounds.size(),
                    errors, tps[tps.length / 2], ms(pct(lat, 50)), ms(pct(lat, 95)), ms(lat[lat.length - 1]),
                    retries, maxRetry, gaveUp, waits ? String.format(Locale.ROOT, "%.1f", ms(pct(wait, 95))) : "-"));
        }
        sb.append("\n라운드별 (성공 수 / DB 최종 kg):\n\n");
        for (Map.Entry<String, List<Round>> e : results.entrySet()) {
            sb.append("- ").append(e.getKey()).append(": ");
            sb.append(String.join(", ", e.getValue().stream()
                    .map(r -> r.successes() + "/" + r.finalAssignedKg().toPlainString()).toList()));
            sb.append('\n');
        }
        return sb.toString();
    }

    private String environment() {
        String mysql = jdbc.queryForObject("SELECT VERSION()", String.class);
        String isolation = jdbc.queryForObject("SELECT @@transaction_isolation", String.class);
        int poolSize = dataSource instanceof HikariDataSource h ? h.getMaximumPoolSize() : -1;
        return String.format(Locale.ROOT, "MySQL %s (%s) · Hikari 풀 %d · Java %s · 프로세서 %d",
                mysql, isolation, poolSize, System.getProperty("java.version"), Runtime.getRuntime().availableProcessors());
    }

    private static long pct(long[] sorted, int p) {
        int idx = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(idx, sorted.length - 1))];
    }

    private static double ms(long nanos) {
        return nanos / 1e6;
    }
}

package com.example.RecycleProject.dispatch.internal.algorithm;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CVRPLIB X 세트 벤치마크 (docs/w4-api-contract.md §6). 일반 테스트에서는 빠진다(태그 benchmark).
 * 실행: {@code ./gradlew benchmark} → build/benchmark/w4-benchmark-table.md (표) 를 docs/w4-benchmark.md 에 옮긴다.
 * <p>
 * 시간: 인스턴스마다 워밍업 {@value #WARMUP}회 뒤 {@value #RUNS}회 실행의 중앙값(ms). 알고리즘이 결정적이라 거리는 매번 같다.
 */
@Tag("benchmark")
class CvrplibBenchmark {

    static final List<String> INSTANCES = List.of(
            "X-n101-k25", "X-n106-k14", "X-n110-k13", "X-n115-k10", "X-n120-k6",
            "X-n125-k30", "X-n129-k18", "X-n134-k13", "X-n139-k10", "X-n143-k7");
    private static final int WARMUP = 3;
    private static final int RUNS = 7;

    @Test
    void run() throws Exception {
        StringBuilder table = new StringBuilder();
        table.append("| 인스턴스 | n | 최적해 | Savings 거리 | Savings gap | Savings ms | +LS 거리 | +LS gap | +LS ms(합계) | 차량(최적 k → Savings → +LS) |\n");
        table.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---|\n");
        double sumGapS = 0, sumGapL = 0;
        for (String name : INSTANCES) {
            CvrplibInstance x = CvrplibInstance.load(name);
            VrpProblem p = x.toProblem();

            for (int w = 0; w < WARMUP; w++) VrpSolver.solve(p);
            long[] savingsMs = new long[RUNS];
            long[] totalMs = new long[RUNS];
            VrpSolver.Result r = null;
            for (int k = 0; k < RUNS; k++) {
                r = VrpSolver.solve(p);
                savingsMs[k] = r.savingsNanos();
                totalMs[k] = r.totalNanos();
            }
            assertThat(r.improved().unassigned()).isEmpty();
            for (int v = 0; v < p.vehicleCount(); v++) assertThat(r.improved().load(p, v)).isLessThanOrEqualTo(x.capacity());

            double s = r.savingsOnly().totalDistance();
            double l = r.improved().totalDistance();
            double gapS = (s - x.optimalCost()) / x.optimalCost();
            double gapL = (l - x.optimalCost()) / x.optimalCost();
            sumGapS += gapS;
            sumGapL += gapL;
            table.append(String.format(Locale.ROOT, "| %s | %d | %.0f | %.0f | %.2f%% | %.1f | %.0f | %.2f%% | %.1f | %d → %d → %d |%n",
                    name, p.customerCount(), x.optimalCost(), s, gapS * 100, median(savingsMs) / 1e6,
                    l, gapL * 100, median(totalMs) / 1e6,
                    x.optimalRoutes().size(), r.savingsOnly().usedVehicles(), r.improved().usedVehicles()));
        }
        table.append(String.format(Locale.ROOT, "| **평균** | | | | **%.2f%%** | | | **%.2f%%** | | |%n",
                sumGapS / INSTANCES.size() * 100, sumGapL / INSTANCES.size() * 100));

        String env = String.format(Locale.ROOT, "Java %s, %s %s, 가용 프로세서 %d",
                System.getProperty("java.version"), System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors());
        Path out = Path.of("build", "benchmark", "w4-benchmark-table.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, table + "\n환경: " + env + "\n", StandardCharsets.UTF_8);
        System.out.println(table);
        System.out.println(env);
    }

    private static double median(long[] values) {
        long[] sorted = Arrays.copyOf(values, values.length);
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }
}

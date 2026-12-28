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
 * Solomon VRPTW 벤치마크 (implementation-plan §5-2b). 일반 테스트에서는 빠진다(태그 benchmark).
 * 실행: {@code ./gradlew benchmark} → build/benchmark/w4-solomon-table.md 를 docs/w4-benchmark.md 에 옮긴다.
 * 비교 기준: 같은 PyVRP 사본의 BKS (DIMACS 규칙 = 총거리 최소, 소수 첫째 자리 버림). 우리 목적도 총거리라 같은 잣대다.
 * 같은 인스턴스를 시간창 없이(용량만) 푼 결과도 함께 적는다 → 시간창이 차량 수 · 거리를 얼마나 늘리는지.
 */
@Tag("benchmark")
class SolomonBenchmark {

    static final List<String> INSTANCES = List.of("C101", "C102", "R101", "R102", "RC101", "RC102");
    private static final int WARMUP = 3;
    private static final int RUNS = 7;

    @Test
    void run() throws Exception {
        StringBuilder table = new StringBuilder();
        table.append("| 인스턴스 | BKS 차량 | BKS 거리 | Savings+TW 차량 | Savings+TW 거리 | gap | +LS 차량 | +LS 거리 | +LS gap | 미배정 | ms(합계) | 시간창 없이 차량 · 거리 |\n");
        table.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|\n");
        double sumGapS = 0, sumGapL = 0;
        for (String name : INSTANCES) {
            SolomonInstance x = SolomonInstance.load(name);
            VrpProblem p = x.toProblem(true);

            for (int w = 0; w < WARMUP; w++) VrpSolver.solve(p);
            long[] totalNs = new long[RUNS];
            VrpSolver.Result r = null;
            for (int k = 0; k < RUNS; k++) {
                r = VrpSolver.solve(p);
                totalNs[k] = r.totalNanos();
            }
            for (VrpSolution s : List.of(r.savingsOnly(), r.improved())) {
                for (int v = 0; v < p.vehicleCount(); v++) {
                    assertThat(p.schedule(v, s.routes().get(v)).feasible()).as(name).isTrue();
                    assertThat(s.load(p, v)).isLessThanOrEqualTo(x.capacity());
                }
            }
            VrpSolution plain = VrpSolver.solve(x.toProblem(false)).improved();

            double s = r.savingsOnly().totalDistance();
            double l = r.improved().totalDistance();
            double gapS = (s - x.bestCost()) / x.bestCost();
            double gapL = (l - x.bestCost()) / x.bestCost();
            sumGapS += gapS;
            sumGapL += gapL;
            table.append(String.format(Locale.ROOT,
                    "| %s | %d | %.1f | %d | %.1f | %.2f%% | %d | %.1f | %.2f%% | %d | %.1f | %d · %.1f |%n",
                    name, x.bestRoutes().size(), x.bestCost(),
                    r.savingsOnly().usedVehicles(), s, gapS * 100,
                    r.improved().usedVehicles(), l, gapL * 100, r.improved().unassigned().size(),
                    median(totalNs) / 1e6, plain.usedVehicles(), plain.totalDistance()));
        }
        table.append(String.format(Locale.ROOT, "| **평균** | | | | | **%.2f%%** | | | **%.2f%%** | | | |%n",
                sumGapS / INSTANCES.size() * 100, sumGapL / INSTANCES.size() * 100));

        String env = String.format(Locale.ROOT, "Java %s, %s %s, 가용 프로세서 %d",
                System.getProperty("java.version"), System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors());
        Path out = Path.of("build", "benchmark", "w4-solomon-table.md");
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

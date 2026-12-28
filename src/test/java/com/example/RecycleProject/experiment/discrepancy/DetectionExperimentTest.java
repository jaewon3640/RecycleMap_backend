package com.example.RecycleProject.experiment.discrepancy;

import com.example.RecycleProject.discrepancy.internal.judgement.ControlChart;
import com.example.RecycleProject.discrepancy.internal.judgement.ControlChart.Mark;
import com.example.RecycleProject.discrepancy.internal.judgement.ErrorRate;
import com.example.RecycleProject.experiment.discrepancy.SyntheticWeighings.Label;
import com.example.RecycleProject.experiment.discrepancy.SyntheticWeighings.Point;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/** W6 실험 1 ~ 3 (docs/w6-discrepancy-experiments.md): 고정 10% vs I-MR 감지율과 편향 감지까지 걸린 건수. DB 없이 판정 코드만 돌린다. */
@Tag("discrepancy-experiment")
class DetectionExperimentTest {

    static final BigDecimal TOLERANCE = new BigDecimal("0.10");
    static final int BASELINE_N = 20, RUN_LENGTH = 8;
    private static final int SEEDS = 100, GENERATORS = 20, POINTS = 200, BIAS_FROM = 100;

    record Judged(Point point, boolean fixed, Mark mark, boolean cleanBaseline) {
    }

    private static final Map<String, Predicate<Judged>> METHODS = new LinkedHashMap<>();

    static {
        METHODS.put("고정 10%", Judged::fixed);
        METHODS.put("I-MR Rule 1", j -> j.mark().rule1());
        METHODS.put("I-MR Rule 2", j -> j.mark().rule2());
        METHODS.put("I-MR 합 (Rule 1 또는 2)", j -> j.mark().rule1() || j.mark().rule2());
    }

    static List<Judged> judge(List<Point> points) {
        ControlChart chart = ControlChart.judge(points.stream().map(Point::errorRate).toList(), BASELINE_N, RUN_LENGTH);
        boolean clean = points.subList(0, Math.min(BASELINE_N, points.size())).stream().allMatch(p -> p.label() == Label.NORMAL);
        List<Judged> judged = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            judged.add(new Judged(points.get(i), ErrorRate.exceeds(points.get(i).errorRate(), TOLERANCE), chart.marks().get(i), clean));
        }
        return judged;
    }

    @Test
    @DisplayName("감지율: 배출자 20곳 × 200건 × 시드 100개. 이상치 3%, 1곳은 101번째 건부터 신고량 -8%")
    void detection() throws IOException {
        List<Judged> plain = new ArrayList<>(), biased = new ArrayList<>();
        for (int seed = 1; seed <= SEEDS; seed++) {
            Random random = new Random(seed);
            for (int g = 0; g < GENERATORS; g++) {
                (g == 0 ? biased : plain).addAll(judge(SyntheticWeighings.generator(random, POINTS, g == 0 ? BIAS_FROM : POINTS, SyntheticWeighings.BIAS, SyntheticWeighings.OUTLIER_RATE)));
            }
        }
        List<Judged> all = new ArrayList<>(plain);
        all.addAll(biased);
        StringBuilder out = new StringBuilder("# 감지율 (자동 생성)\n");
        section(out, "전체 (이상치 + 편향)", all);
        section(out, "편향 없는 배출자 (이상치만)", plain);
        section(out, "편향 없는 배출자 · 기준 구간에 이상치 없음", plain.stream().filter(Judged::cleanBaseline).toList());
        section(out, "편향 없는 배출자 · 기준 구간에 이상치 있음", plain.stream().filter(j -> !j.cleanBaseline()).toList());
        section(out, "편향된 배출자", biased);

        out.append("\n## 이상치 크기별 재현율 (편향 없는 배출자)\n\n| 주입한 오차 | 건수 | 고정 10% | Rule 1 | Rule 1 (깨끗한 기준 구간) |\n|---|---:|---:|---:|---:|\n");
        double[] bands = {0.05, 0.10, 0.15, 0.20, 0.30};
        for (int b = 0; b + 1 < bands.length; b++) {
            double low = bands[b], high = bands[b + 1];
            List<Judged> band = plain.stream().filter(j -> j.point().label() == Label.OUTLIER && j.point().injected() >= low && j.point().injected() < high).toList();
            out.append(String.format(Locale.ROOT, "| %.0f ~ %.0f%% | %d | %s | %s | %s |%n", low * 100, high * 100, band.size(), rate(band, Judged::fixed),
                    rate(band, j -> j.mark().rule1()), rate(band.stream().filter(Judged::cleanBaseline).toList(), j -> j.mark().rule1())));
        }
        write("1-detection.md", out.toString());
        assertThat(all).hasSize(SEEDS * GENERATORS * POINTS);
    }

    @Test
    @DisplayName("편향 감지: 편향 시작 뒤 몇 건 만에 처음 걸리나 (배출자 2,000곳, 이상치 없음 · 3%)")
    void pointsUntilBiasDetected() throws IOException {
        int trials = 2000;
        StringBuilder out = new StringBuilder("# 편향 감지까지 걸린 건수 (자동 생성)\n");
        record Case(double bias, double outliers) {
        }
        for (Case c : List.of(new Case(SyntheticWeighings.BIAS, 0), new Case(SyntheticWeighings.BIAS, SyntheticWeighings.OUTLIER_RATE),
                new Case(-0.05, SyntheticWeighings.OUTLIER_RATE))) { // -5% 는 계약에 없는 보조 측정: 편향이 허용오차에서 더 멀 때
            out.append(String.format(Locale.ROOT, "%n## 신고량 %.0f%%, 이상치 %.0f%%%n%n편향이 시작된 건을 1번째로 센다. 편향된 점(이상치 제외)이 처음 걸린 순서.%n%n", c.bias() * 100, c.outliers() * 100))
                    .append("| 방법 | 100건 안에 감지 | 8건 안에 감지 | p50 | p95 | 최대 | 편향된 점의 재현율 |\n|---|---:|---:|---:|---:|---:|---:|\n");
            Map<String, List<Integer>> delays = new LinkedHashMap<>();
            Map<String, long[]> hits = new LinkedHashMap<>();
            Random random = new Random(20261228);
            for (int t = 0; t < trials; t++) {
                List<Judged> judged = judge(SyntheticWeighings.generator(random, POINTS, BIAS_FROM, c.bias(), c.outliers()));
                METHODS.forEach((name, flagged) -> {
                    long[] hit = hits.computeIfAbsent(name, k -> new long[2]);
                    int first = 0;
                    for (int i = BIAS_FROM; i < POINTS; i++) {
                        if (judged.get(i).point().label() != Label.BIASED) continue;
                        hit[1]++;
                        if (!flagged.test(judged.get(i))) continue;
                        hit[0]++;
                        if (first == 0) first = i - BIAS_FROM + 1;
                    }
                    List<Integer> list = delays.computeIfAbsent(name, k -> new ArrayList<>());
                    if (first > 0) list.add(first);
                });
            }
            delays.forEach((name, d) -> {
                Collections.sort(d);
                long[] hit = hits.get(name);
                out.append(String.format(Locale.ROOT, "| %s | %.1f%% | %.1f%% | %s | %s | %s | %.1f%% |%n", name, 100.0 * d.size() / trials,
                        100.0 * d.stream().filter(x -> x <= 8).count() / trials, pct(d, 50), pct(d, 95), pct(d, 100), 100.0 * hit[0] / hit[1]));
            });
        }
        write("2-bias.md", out.toString());
    }

    private static void section(StringBuilder out, String title, List<Judged> judged) {
        long positives = judged.stream().filter(j -> j.point().label() != Label.NORMAL).count();
        out.append(String.format(Locale.ROOT, "%n## %s%n%n점 %d개, 라벨 붙은 점 %d개%n%n| 방법 | 걸린 점 | 맞음 | 재현율 | 정밀도 | 정상 점을 잘못 잡은 비율 |%n|---|---:|---:|---:|---:|---:|%n", title, judged.size(), positives));
        METHODS.forEach((name, flagged) -> {
            long found = judged.stream().filter(flagged).count();
            long correct = judged.stream().filter(flagged).filter(j -> j.point().label() != Label.NORMAL).count();
            out.append(String.format(Locale.ROOT, "| %s | %d | %d | %s | %s | %.2f%% |%n", name, found, correct, ratio(correct, positives), ratio(correct, found),
                    100.0 * (found - correct) / (judged.size() - positives)));
        });
    }

    private static String rate(List<Judged> judged, Predicate<Judged> flagged) {
        return ratio(judged.stream().filter(flagged).count(), judged.size());
    }

    private static String ratio(long part, long total) {
        return total == 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", 100.0 * part / total);
    }

    private static String pct(List<Integer> sorted, int p) {
        return sorted.isEmpty() ? "-" : String.valueOf(sorted.get((int) Math.ceil(p / 100.0 * sorted.size()) - 1));
    }

    static void write(String file, String text) throws IOException {
        System.out.println(text);
        Path path = Path.of("build", "discrepancy", file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }
}

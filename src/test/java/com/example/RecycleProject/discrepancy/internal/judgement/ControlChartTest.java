package com.example.RecycleProject.discrepancy.internal.judgement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 판정 규칙의 경계값 (계약 §2). Spring 없이 돈다. */
class ControlChartTest {

    private static final int N = 4;
    private static final int RUN = 8;

    // ── 오차율 · FIXED ──

    @ParameterizedTest(name = "신고 {0} · 계근 {1} → {2}")
    @CsvSource({
            "1000, 1100,    0.1000",
            "1000,  900,   -0.1000",
            "3,       2,   -0.3333",
            "8000, 8000.4,  0.0001",    // 0.00005 → 올림
            "8000, 7999.6, -0.0001",    // -0.00005 → 0 에서 먼 쪽
            "8000, 8000.3,  0.0000",
            "0.1,  20000,  99999.9999", // 저장 한계에서 자른다
    })
    @DisplayName("오차율은 소수 4자리 HALF_UP")
    void errorRate(BigDecimal declared, BigDecimal net, BigDecimal expected) {
        assertThat(ErrorRate.of(declared, net)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"0.1000, false", "0.1001, true", "-0.1000, false", "-0.1001, true", "0.0000, false"})
    @DisplayName("FIXED: 허용오차와 같으면 정상, 넘으면 불일치")
    void fixed(BigDecimal e, boolean flagged) {
        assertThat(ErrorRate.exceeds(e, new BigDecimal("0.10"))).isEqualTo(flagged);
    }

    // ── 기준선 ──

    @Test
    @DisplayName("기준선: 손으로 계산한 값과 같다 (CL 0.01, MR̄ 0.02, σ 0.02/1.128, 한계 ±3σ), 기준 구간 뒤의 점은 넣지 않는다")
    void baselineByHand() {
        ControlChart chart = judge("0.00", "0.02", "0.00", "0.02", "0.50");
        Baseline b = chart.baseline();
        assertThat(b.n()).isEqualTo(4);
        assertThat(b.centerLine()).isEqualByComparingTo("0.01");
        assertThat(b.mrBar()).isEqualByComparingTo("0.02");
        assertThat(b.sigma()).isEqualByComparingTo("0.01773050");
        assertThat(b.ucl()).isEqualByComparingTo("0.06319150");
        assertThat(b.lcl()).isEqualByComparingTo("-0.04319150");
    }

    @Test
    @DisplayName("기준 건수보다 1건 모자라면 판정하지 않고, 딱 맞으면 판정한다")
    void notEnoughSamples() {
        ControlChart below = judge("0.00", "0.02", "9.00");
        assertThat(below.baseline()).isNull();
        assertThat(below.marks()).hasSize(3).containsOnly(new ControlChart.Mark(false, false, false));

        ControlChart exact = judge("0.00", "0.02", "0.00", "0.02");
        assertThat(exact.baseline()).isNotNull();
        assertThat(exact.marks()).allMatch(ControlChart.Mark::inBaseline);
        assertThat(ControlChart.judge(List.of(), N, RUN).baseline()).isNull();
    }

    @Test
    @DisplayName("설정이 잘못되면 (기준 1건) 계산할 수 없으므로 예외")
    void invalidSettings() {
        assertThatThrownBy(() -> ControlChart.judge(List.of(), 1, RUN)).isInstanceOf(IllegalArgumentException.class);
    }

    // ── Rule 1 ──

    @Test
    @DisplayName("Rule 1: 한계 바로 안쪽은 정상, 바로 바깥은 이탈 (위 · 아래)")
    void rule1Limits() {
        // UCL 0.0631915, LCL -0.0431915
        ControlChart chart = judge("0.00", "0.02", "0.00", "0.02", "0.0631", "0.0632", "-0.0431", "-0.0432");
        assertThat(rule1(chart)).containsExactly(false, false, false, false, false, true, false, true);
    }

    @Test
    @DisplayName("Rule 1: 기준 구간이 모두 같은 값이면 σ = 0 이고, 한계 위(= CL)는 정상, 조금만 달라도 이탈")
    void rule1ZeroSigma() {
        ControlChart chart = judge("0.01", "0.01", "0.01", "0.01", "0.01", "0.0101");
        assertThat(chart.baseline().ucl()).isEqualByComparingTo(chart.baseline().lcl()).isEqualByComparingTo("0.01");
        assertThat(rule1(chart)).containsExactly(false, false, false, false, false, true);
    }

    @Test
    @DisplayName("Rule 1: 기준 구간 안의 점도 판정한다")
    void rule1InsideBaseline() {
        List<BigDecimal> points = new ArrayList<>(IntStream.range(0, 20).mapToObj(i -> e("0.00")).toList());
        points.set(10, e("1.00")); // CL 0.05, MR̄ 2/19, UCL 약 0.33
        ControlChart chart = ControlChart.judge(points, 20, RUN);
        assertThat(chart.marks().get(10)).isEqualTo(new ControlChart.Mark(true, false, true));
        assertThat(rule1(chart)).filteredOn(x -> x).hasSize(1);
    }

    // ── Rule 2 ── (기준 구간 0.00 0.02 0.00 0.02 → CL 0.01, 마지막 점이 위쪽 연속 1점째)

    @Test
    @DisplayName("Rule 2: 7점까지는 정상, 정확히 8점째부터 연속이 끊길 때까지 모두 표시")
    void rule2ExactlyEight() {
        ControlChart chart = judge("0.00", "0.02", "0.00", "0.02",
                "0.02", "0.02", "0.02", "0.02", "0.02", "0.02",  // 위쪽 2 ~ 7점째
                "0.02", "0.02", "0.02",                          // 8, 9, 10점째
                "0.00", "0.02");                                 // 반대쪽, 다시 1점째
        assertThat(rule2Indexes(chart)).containsExactly(10, 11, 12);
    }

    @Test
    @DisplayName("Rule 2: 아래쪽 연속도 같다")
    void rule2Below() {
        ControlChart chart = judge("0.00", "0.02", "0.02", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00");
        assertThat(rule2Indexes(chart)).containsExactly(10);
    }

    @Test
    @DisplayName("Rule 2: e = CL 인 점은 연속을 끊고 자신도 세지 않는다")
    void rule2CenterBreaks() {
        ControlChart chart = judge("0.00", "0.02", "0.00", "0.02",
                "0.02", "0.02", "0.02", "0.02", "0.02", "0.02",  // 7점째까지
                "0.01",                                          // CL 과 같음 → 끊김
                "0.02", "0.02", "0.02", "0.02", "0.02", "0.02", "0.02", "0.02"); // 다시 1 ~ 8점째
        assertThat(rule2Indexes(chart)).containsExactly(18);
    }

    @Test
    @DisplayName("Rule 2: 모든 점이 CL 이면 아무리 이어져도 표시하지 않는다")
    void rule2AllOnCenter() {
        ControlChart chart = ControlChart.judge(IntStream.range(0, 30).mapToObj(i -> e("0.0123")).toList(), 20, RUN);
        assertThat(rule2Indexes(chart)).isEmpty();
    }

    @Test
    @DisplayName("Rule 2: 연속이 기준 구간에서 시작해 밖으로 이어져도, 기준 구간 안에서 8점이 차도 표시한다")
    void rule2AcrossBaseline() {
        List<BigDecimal> points = new ArrayList<>();
        for (int i = 0; i < 10; i++) points.add(e("0.00"));
        for (int i = 0; i < 12; i++) points.add(e("0.02")); // 기준 20건: 앞 10 아래, 뒤 10 위
        ControlChart chart = ControlChart.judge(points, 20, RUN);
        assertThat(rule2Indexes(chart)).containsExactly(7, 8, 9, 17, 18, 19, 20, 21);
    }

    private static ControlChart judge(String... values) {
        return ControlChart.judge(java.util.Arrays.stream(values).map(ControlChartTest::e).toList(), N, RUN);
    }

    private static BigDecimal e(String value) {
        return new BigDecimal(value).setScale(ErrorRate.SCALE);
    }

    private static List<Boolean> rule1(ControlChart chart) {
        return chart.marks().stream().map(ControlChart.Mark::rule1).toList();
    }

    private static List<Integer> rule2Indexes(ControlChart chart) {
        return IntStream.range(0, chart.marks().size()).filter(i -> chart.marks().get(i).rule2()).boxed().toList();
    }
}

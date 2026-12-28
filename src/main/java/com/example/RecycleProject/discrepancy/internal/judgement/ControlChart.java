package com.example.RecycleProject.discrepancy.internal.judgement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 배출자 한 곳의 I-MR 관리도 판정 (계약 §2-2). marks 는 넣은 점과 같은 순서다.
 * baseline 이 null 이면 기준 건수가 모자라 판정하지 않은 것이고, 모든 표시가 false 다.
 */
public record ControlChart(Baseline baseline, List<Mark> marks) {

    public record Mark(boolean rule1, boolean rule2, boolean inBaseline) {
    }

    /**
     * @param errorRates 계근 시각 오름차순
     * @param baselineN  기준 구간 건수 (2 이상)
     * @param runLength  같은 쪽 연속 몇 점부터 Rule 2 인가
     */
    public static ControlChart judge(List<BigDecimal> errorRates, int baselineN, int runLength) {
        if (baselineN < 2 || runLength < 1) throw new IllegalArgumentException("baselineN >= 2, runLength >= 1");
        List<Mark> marks = new ArrayList<>(errorRates.size());
        if (errorRates.size() < baselineN) {
            errorRates.forEach(e -> marks.add(new Mark(false, false, false)));
            return new ControlChart(null, marks);
        }
        Baseline baseline = Baseline.of(errorRates.subList(0, baselineN));
        int side = 0;
        int run = 0;
        for (int i = 0; i < errorRates.size(); i++) {
            BigDecimal e = errorRates.get(i);
            int current = baseline.sideOf(e);
            if (current == 0) run = 0;          // 중심선 위의 점은 어느 쪽도 아니라 연속을 끊는다
            else if (current == side) run++;
            else run = 1;
            side = current;
            marks.add(new Mark(baseline.isOutside(e), run >= runLength, i < baselineN));
        }
        return new ControlChart(baseline, marks);
    }
}

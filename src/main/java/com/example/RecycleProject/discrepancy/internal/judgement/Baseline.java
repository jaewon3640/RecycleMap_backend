package com.example.RecycleProject.discrepancy.internal.judgement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * I-MR 관리도의 기준선: 처음 n건으로만 계산한다.
 * CL = 평균(e), MR̄ = 이웃한 두 점 차이의 평균, σ = MR̄ / 1.128, 한계 = CL ± 3σ.
 */
public record Baseline(int n, BigDecimal centerLine, BigDecimal mrBar, BigDecimal sigma, BigDecimal ucl, BigDecimal lcl) {

    /** 이웃한 두 값의 범위로 σ 를 어림할 때 쓰는 상수 d2 (n = 2). */
    private static final BigDecimal D2 = new BigDecimal("1.128");
    private static final BigDecimal THREE = BigDecimal.valueOf(3);
    static final int SCALE = 8;

    static Baseline of(List<BigDecimal> firstPoints) {
        int n = firstPoints.size();
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal movingRanges = BigDecimal.ZERO;
        for (int i = 0; i < n; i++) {
            sum = sum.add(firstPoints.get(i));
            if (i > 0) movingRanges = movingRanges.add(firstPoints.get(i).subtract(firstPoints.get(i - 1)).abs());
        }
        BigDecimal center = sum.divide(BigDecimal.valueOf(n), SCALE, RoundingMode.HALF_UP);
        BigDecimal mrBar = movingRanges.divide(BigDecimal.valueOf(n - 1), SCALE, RoundingMode.HALF_UP);
        BigDecimal sigma = mrBar.divide(D2, SCALE, RoundingMode.HALF_UP);
        BigDecimal margin = sigma.multiply(THREE);
        return new Baseline(n, center, mrBar, sigma, center.add(margin), center.subtract(margin));
    }

    /** Rule 1: 한계를 넘었나 (한계 위의 점은 정상). */
    boolean isOutside(BigDecimal errorRate) {
        return errorRate.compareTo(ucl) > 0 || errorRate.compareTo(lcl) < 0;
    }

    /** 중심선의 위 +1, 아래 -1, 정확히 위에 있으면 0. */
    int sideOf(BigDecimal errorRate) {
        return errorRate.compareTo(centerLine);
    }
}

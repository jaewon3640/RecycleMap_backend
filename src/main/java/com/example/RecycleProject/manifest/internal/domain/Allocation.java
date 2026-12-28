package com.example.RecycleProject.manifest.internal.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** 트럭 순중량을 인계서에 나눈 방식 (docs/mqtt-api-contract.md §5b-2). */
public enum Allocation {
    SINGLE, PROPORTIONAL;

    /**
     * 순중량을 신고량 비율로 나눈다 (kg 소수 1자리). 앞의 건들은 반올림하고, 마지막 건은 남은 무게를 받는다 → 합계는 항상 truckNetKg.
     * 아주 가벼운 무게를 여러 건으로 나누면 앞의 반올림이 전체를 넘어 마지막이 음수가 될 수 있다 (0.2kg ÷ 4건). 그때만 버림으로 나눈다.
     */
    public static List<BigDecimal> split(BigDecimal truckNetKg, List<BigDecimal> declaredKg) {
        List<BigDecimal> shares = split(truckNetKg, declaredKg, RoundingMode.HALF_UP);
        return shares.get(shares.size() - 1).signum() >= 0 ? shares : split(truckNetKg, declaredKg, RoundingMode.DOWN);
    }

    private static List<BigDecimal> split(BigDecimal truckNetKg, List<BigDecimal> declaredKg, RoundingMode rounding) {
        BigDecimal total = declaredKg.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        List<BigDecimal> shares = new ArrayList<>();
        BigDecimal rest = truckNetKg;
        for (int i = 0; i < declaredKg.size() - 1; i++) {
            BigDecimal share = truckNetKg.multiply(declaredKg.get(i)).divide(total, 1, rounding);
            shares.add(share);
            rest = rest.subtract(share);
        }
        shares.add(rest);
        return shares;
    }
}

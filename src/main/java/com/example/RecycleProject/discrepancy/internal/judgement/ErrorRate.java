package com.example.RecycleProject.discrepancy.internal.judgement;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 오차율 e = (net - declared) / declared. 소수 4자리로 반올림한 값을 저장하고, 판정도 그 값으로 한다 (계약 §0, §4b-8). */
public final class ErrorRate {

    public static final int SCALE = 4;
    /** 저장할 수 있는 가장 큰 값 (DECIMAL(9,4)). 신고량을 0.1kg 처럼 잘못 적은 한 건이 그 달 잡 전체를 실패시키지 않게 여기서 자른다. */
    static final BigDecimal MAX = new BigDecimal("99999.9999");

    private ErrorRate() {
    }

    /** declaredKg 는 0보다 커야 한다 (0 은 대사 대상이 아니다). */
    public static BigDecimal of(BigDecimal declaredKg, BigDecimal netKg) {
        return netKg.subtract(declaredKg).divide(declaredKg, SCALE, RoundingMode.HALF_UP).min(MAX);
    }

    /** FIXED: |e| > tolerance (같으면 정상). */
    public static boolean exceeds(BigDecimal errorRate, BigDecimal tolerance) {
        return errorRate.abs().compareTo(tolerance) > 0;
    }
}

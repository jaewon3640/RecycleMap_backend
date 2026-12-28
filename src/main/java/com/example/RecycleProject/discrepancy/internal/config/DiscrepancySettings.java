package com.example.RecycleProject.discrepancy.internal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** 판정 설정값 (계약 §1). 계산할 수 없는 값이면 앱이 뜨지 않는다. record(final)라서 LogAspect 가 프록시로 감싸는 service 패키지에는 둘 수 없다. */
@Component
public record DiscrepancySettings(@Value("${recycle.discrepancy.tolerance:0.10}") BigDecimal tolerance,
                                  @Value("${recycle.spc.baseline-n:20}") int baselineN,
                                  @Value("${recycle.spc.run-length:8}") int runLength) {

    public DiscrepancySettings {
        if (tolerance.signum() <= 0 || tolerance.compareTo(BigDecimal.TEN) >= 0 || tolerance.stripTrailingZeros().scale() > 4) {
            throw new IllegalArgumentException("recycle.discrepancy.tolerance 는 0 초과 10 미만, 소수 4자리까지입니다: " + tolerance);
        }
        if (baselineN < 2) throw new IllegalArgumentException("recycle.spc.baseline-n 은 2 이상이어야 합니다: " + baselineN);
        if (runLength < 1) throw new IllegalArgumentException("recycle.spc.run-length 는 1 이상이어야 합니다: " + runLength);
    }
}

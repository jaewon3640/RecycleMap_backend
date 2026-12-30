package com.example.RecycleProject.settlement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;

/** 정산이 끝난 인계서의 배출 회사 청구. pricePerTon 은 그 청구에 실제로 쓴 단가다. */
public record SettledCharge(Long manifestId, Long companyId, YearMonth period, BigDecimal netKg, BigDecimal pricePerTon) {

    private static final BigDecimal KG_PER_TON = BigDecimal.valueOf(1000);

    /** 무게를 claimedKg 로 고칠 때 원장에 더할 금액(원) = (claimedKg - netKg) × 단가 / 1000, HALF_UP. 청구가 줄면 음수. */
    public long adjustmentFor(BigDecimal claimedKg) {
        return claimedKg.subtract(netKg).multiply(pricePerTon).divide(KG_PER_TON, 0, RoundingMode.HALF_UP).longValueExact();
    }
}

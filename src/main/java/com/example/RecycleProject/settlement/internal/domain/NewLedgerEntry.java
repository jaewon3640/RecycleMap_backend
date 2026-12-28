package com.example.RecycleProject.settlement.internal.domain;

import java.time.YearMonth;

/** 새로 쓸 원장 행. amount 는 부호를 붙인 값. manifestId 는 잡이 쓴 행에만, idempotencyKey 는 API 가 쓴 행에만 있다. */
public record NewLedgerEntry(Long companyId, LedgerType type, long amount, Long manifestId, YearMonth period,
                             String memo, String idempotencyKey) {

    public static NewLedgerEntry settled(Long companyId, LedgerType type, long amount, Long manifestId, YearMonth period) {
        return new NewLedgerEntry(companyId, type, amount, manifestId, period, null, null);
    }
}

package com.example.RecycleProject.settlement;

import java.time.YearMonth;
import java.util.Collection;
import java.util.Map;

/** 계근 대사(discrepancy) 모듈이 정산 금액을 확인하고 고치는 통로 (docs/w6-api-contract.md §4 수락). */
public interface SettlementAdjustPort {

    /** 인계서 id → 배출 회사 청구. 아직 정산되지 않은(원장에 CHARGE 가 없는) 인계서는 결과에 없다. */
    Map<Long, SettledCharge> findCharges(Collection<Long> manifestIds);

    /** 인계서 → 월 정산 잡이 그 인계서를 넣는 달 (PROCESSED 된 시각의 달). 아직 처리되지 않은 인계서는 결과에 없다. */
    Map<Long, YearMonth> findExpectedPeriods(Collection<Long> manifestIds);

    /**
     * ADJUST 원장 1행을 쓰고 원장 id 를 돌려준다. W5 조정 API 와 같은 코드라 idempotencyKey 가 같으면 원장이 늘지 않는다.
     * 호출한 쪽 트랜잭션에 합류한다: 뒤에서 실패하면 원장도 함께 롤백된다.
     */
    Long adjust(String idempotencyKey, Long companyId, long amount, YearMonth period, String memo);
}

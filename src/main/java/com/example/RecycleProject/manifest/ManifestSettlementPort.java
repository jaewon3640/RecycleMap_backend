package com.example.RecycleProject.manifest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 정산(settlement) 모듈이 인계서와 계근을 읽는 유일한 통로 (docs/w5-api-contract.md §0). 읽기만 한다.
 * 정산 모듈은 manifest.internal 을 모른다 (ArchitectureTest 가 확인).
 */
public interface ManifestSettlementPort {

    /**
     * from 이상 to 미만(서울 시각)에 PROCESSED 가 된 인계서, id 오름차순, id > afterId 인 것부터 최대 limit 건.
     * PROCESSED 는 마지막 상태이고 계근 뒤에만 갈 수 있으므로 이력 · 계근이 정확히 1건씩 있다.
     */
    List<ProcessedManifest> findProcessed(LocalDateTime from, LocalDateTime to, long afterId, int limit);

    /** id 로 찾는다 (이미 정산한 인계서의 단가를 되찾을 때). PROCESSED 가 아닌 id 는 결과에 없다. */
    List<ProcessedManifest> findProcessed(Collection<Long> manifestIds);

    /** 인계서 id → 계근 순중량(kg). 계근이 없는 id 는 결과에 없다. */
    Map<Long, BigDecimal> findNetKg(Collection<Long> manifestIds);
}

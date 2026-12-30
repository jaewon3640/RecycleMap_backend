package com.example.RecycleProject.manifest;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 계근 대사(discrepancy) 모듈이 인계서와 계근을 읽는 유일한 통로 (docs/w6-api-contract.md §0). 읽기만 한다.
 * 대상 = 계근이 있고 RECEIVED · PROCESSED 이며 신고량이 0 이 아닌 인계서. 시각은 모두 계근 시각(서울)이다.
 */
public interface ManifestDiscrepancyPort {

    /** 계근 시각이 from 이상 to 미만인 대상, id 오름차순, id > afterId 인 것부터 최대 limit 건. */
    List<WeighedManifest> findWeighed(LocalDateTime from, LocalDateTime to, long afterId, int limit);

    /** 배출 회사 → 대상 전체 이력, 계근 시각 오름차순 (같은 시각이면 id 순). 대상이 없는 회사는 결과에 없다. */
    Map<Long, List<WeighedManifest>> findHistory(Collection<Long> emitterIds);

    /** 배출 회사 → 그 기간의 대상 건수. */
    Map<Long, Integer> countWeighed(LocalDateTime from, LocalDateTime to);

    /** 배출 회사 → 지금까지의 대상 건수 (모든 달). 대상이 없는 회사는 결과에 없다. */
    Map<Long, Integer> countHistory(Collection<Long> emitterIds);
}

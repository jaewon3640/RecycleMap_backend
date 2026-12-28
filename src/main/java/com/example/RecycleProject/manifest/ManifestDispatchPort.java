package com.example.RecycleProject.manifest;

import com.example.RecycleProject.auth.AuthenticatedActor;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 배차(dispatch) 모듈이 인계서를 읽고 배정하는 유일한 통로 (docs/w4-api-contract.md §2 manifestPort).
 * 배차 모듈은 manifest.internal 을 모른다 (ArchitectureTest 가 확인).
 */
public interface ManifestDispatchPort {

    /**
     * REQUESTED 인계서, id 오름차순. processorId 가 null 이면 모든 처리 회사.
     * date 가 있으면 pickupDate 가 null 이거나 date 와 같은 것만 (w4 §4e), null 이면 날짜 무관 전체.
     */
    List<DispatchableManifest> findRequested(Long processorId, LocalDate date);

    /** id → 인계서. 없는 id 는 결과에 없다. */
    Map<Long, DispatchableManifest> findManifests(Collection<Long> manifestIds);

    /** W3 ManifestSummary 형식. ids 순서를 지킨다. */
    List<ManifestSummary> summaries(List<Long> manifestIds);

    /**
     * 배차 확정: REQUESTED → ASSIGNED (운반 회사 지정) + 이력, 호출한 트랜잭션 안에서.
     * 실패하면 ApiException(404 MANIFEST_NOT_FOUND · 403 · 409 ILLEGAL_TRANSITION · 409 CONCURRENT_MODIFICATION) 을 던지고,
     * 호출한 쪽 트랜잭션 전체가 롤백된다.
     */
    void assign(Long manifestId, Long transporterCompanyId, AuthenticatedActor actor, String memo);
}

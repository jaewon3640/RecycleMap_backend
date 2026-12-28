package com.example.RecycleProject.manifest;

import com.example.RecycleProject.auth.AuthenticatedActor;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 계근기(scale) 모듈이 인계서를 읽고 계근을 남기는 유일한 통로 (docs/mqtt-api-contract.md §1, §5b ~ §5d).
 * 쓰기 메서드는 호출한 쪽 트랜잭션에 합류한다. 예외를 던지면 그 트랜잭션 전체가 롤백된다 (여러 건은 전부 아니면 전무).
 */
public interface ManifestWeighingPort {

    /** id → 인계서. 없는 id 는 결과에 없다. */
    Map<Long, WeighableManifest> findManifests(Collection<Long> manifestIds);

    /** 이 처리 회사로 가는 중(IN_TRANSIT)이고 이 운반 회사가 실은 인계서 id. */
    List<Long> findInTransit(Long processorId, Long transporterId);

    /** 처리 회사 → IN_TRANSIT 인계서 요약, id 오름차순 (보류 큐의 수동 매칭 선택지). 없으면 빈 목록. */
    Map<Long, List<ManifestSummary>> inTransitSummaries(Collection<Long> processorIds);

    /**
     * 계근 기록(source = MQTT) + IN_TRANSIT → RECEIVED + 이력.
     * 2건 이상이면 순중량을 신고량 비율로 나누고 반올림 나머지는 목록의 마지막 건에 더한다.
     * 호출한 쪽이 권한을 이미 확인했다고 본다: 전이는 처리 회사의 이름으로 하고, 이력의 actor 만 actorUserId 로 남긴다.
     * 409: 처리 회사가 다르거나 IN_TRANSIT 이 아니면 ILLEGAL_TRANSITION, 이미 계근됐으면 ALREADY_WEIGHED, 동시에 바뀌었으면 CONCURRENT_MODIFICATION.
     */
    void receive(ScaleWeighing weighing, List<Long> manifestIds, Long actorUserId, String memo);

    /** 상태는 그대로 두고 이력에 경고 행(kind = WARNING, from = to)만 남긴다. */
    void warn(Collection<Long> manifestIds, Long actorUserId, String memo);

    /** W3 ManifestDetail, ids 순서. */
    List<ManifestDetailView> details(List<Long> manifestIds, AuthenticatedActor actor);

    /** 메시지 번호 → 그 메시지로 남긴 계근의 몫 (정지점 · 요청 순서). 계근이 없는 메시지는 결과에 없다. */
    Map<String, List<WeighedShare>> findShares(Collection<String> messageIds);
}

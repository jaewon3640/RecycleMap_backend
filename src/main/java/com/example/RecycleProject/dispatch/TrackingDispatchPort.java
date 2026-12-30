package com.example.RecycleProject.dispatch;

import com.example.RecycleProject.manifest.ManifestStatus;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 위치추적(tracking) 모듈이 차량과 배차를 읽는 포트 (docs/w7-api-contract.md §2). */
public interface TrackingDispatchPort {

    record TrackedVehicle(Long id, String plate, Long transporterId) {
    }

    /** manifestStatus = 지금 DB 값 */
    record Stop(int seq, Long manifestId, Double lat, Double lng, OffsetDateTime eta, ManifestStatus manifestStatus) {
    }

    /** 차량 차고 = 경로의 시작 */
    record Depot(Double lat, Double lng) {
    }

    /** 하차 처리시설 = 경로의 끝. 좌표가 아직 없는 사업장은 lat · lng 가 null */
    record Processor(Long id, String name, Double lat, Double lng) {
    }

    /** processor 는 찾을 수 없으면 null */
    record Route(Long dispatchId, Long vehicleId, String plate, DispatchStatus status, Depot depot, List<Stop> stops, Processor processor) {
    }

    Optional<TrackedVehicle> findVehicle(Long vehicleId);

    /** id 순. transporterId 가 null 이면 전체. */
    List<TrackedVehicle> findVehicles(Long transporterId);

    /** 차량 id → 그날 CONFIRMED 배차 id. 그런 배차가 없는 차량은 결과에 없다. */
    Map<Long, Long> confirmedDispatchIds(Collection<Long> vehicleIds, LocalDate date);

    /** 그날의 배차(상태 무관)와 정지점, 차량 id 순. transporterId 가 null 이면 전체. */
    List<Route> findRoutes(LocalDate date, Long transporterId);
}

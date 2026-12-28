package com.example.RecycleProject.dispatch;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 계근기(scale) 모듈이 "이 번호판의 트럭이 그날 무엇을 실었나" 를 묻는 포트 (docs/mqtt-api-contract.md §1-2, §5c-6). */
public interface VehicleDispatchPort {

    record VehicleRef(Long id, Long transporterId) {
    }

    Optional<VehicleRef> findVehicle(String plate);

    /** 그 차량의 그날 CONFIRMED 배차에 든 인계서 id, 정지점 순서. 그런 배차가 없으면 빈 목록. */
    List<Long> confirmedManifestIds(Long vehicleId, LocalDate date);

    /** 주어진 인계서 중 어느 배차(상태 · 날짜 무관)에든 들어 있는 것. */
    Set<Long> dispatchedAmong(Collection<Long> manifestIds);
}

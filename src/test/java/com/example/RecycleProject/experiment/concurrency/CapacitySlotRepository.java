package com.example.RecycleProject.experiment.concurrency;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;

/** 경합 실험 전용 (src/test). 3안 중 비관적 락 · 원자 UPDATE 가 쓰는 쿼리. */
public interface CapacitySlotRepository extends JpaRepository<CapacitySlot, Long> {

    /** 안 1: SELECT … FOR UPDATE — 행 잠금을 잡고 읽는다. 다른 트랜잭션은 커밋될 때까지 기다린다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ExperimentCapacitySlot s where s.id = :id")
    Optional<CapacitySlot> findForUpdate(@Param("id") Long id);

    /**
     * 안 3: 조건부 원자 UPDATE — "아직 들어가면" 만 더한다. 검사와 차감이 한 문장이라 사이에 끼어들 틈이 없다.
     * version 도 올린다: 같은 행을 @Version 으로 읽는 운영 코드가 이 변경을 "동시 수정" 으로 알아채게.
     * @return 1 = 예약됨, 0 = 용량 부족
     */
    @Modifying
    @Query(value = "UPDATE dispatch d JOIN vehicle v ON v.vehicle_id = d.vehicle_id "
            + "SET d.assigned_kg = d.assigned_kg + :kg, d.version = d.version + 1 "
            + "WHERE d.dispatch_id = :id AND d.assigned_kg + :kg <= v.capacity_kg", nativeQuery = true)
    int reserveIfFits(@Param("id") Long id, @Param("kg") BigDecimal kg);
}

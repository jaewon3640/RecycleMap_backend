package com.example.RecycleProject.experiment.concurrency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.Formula;

import java.math.BigDecimal;

/**
 * 경합 실험 전용 (src/test 에만 있다 → 운영 jar 에 들어가지 않는다).
 * dispatch 테이블의 "차량 잔여 용량" 부분만 보는 엔티티: 남은 용량 = vehicle.capacity_kg − dispatch.assigned_kg.
 * 운영 엔티티 Dispatch 와 같은 행 · 같은 version 컬럼을 쓰므로, 여기서 바꾸면 운영 쪽 @Version 도 함께 오른다.
 */
@Entity(name = "ExperimentCapacitySlot")
@Table(name = "dispatch")
public class CapacitySlot {

    @Id
    @Column(name = "dispatch_id")
    private Long id;

    @Column(name = "assigned_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal assignedKg;

    /** 차량 용량 (읽기 전용, 같은 SELECT 의 서브쿼리로 읽는다) */
    @Formula("(select v.capacity_kg from vehicle v where v.vehicle_id = vehicle_id)")
    private BigDecimal capacityKg;

    @Version
    @Column(nullable = false)
    private Long version;

    protected CapacitySlot() {
    }

    public boolean fits(BigDecimal kg) {
        return assignedKg.add(kg).compareTo(capacityKg) <= 0;
    }

    public void reserve(BigDecimal kg) {
        this.assignedKg = assignedKg.add(kg);
    }

    public Long getId() {
        return id;
    }

    public BigDecimal getAssignedKg() {
        return assignedKg;
    }
}

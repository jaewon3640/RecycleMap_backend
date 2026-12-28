package com.example.RecycleProject.dispatch.internal.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Objects;

/** 차량. 운반 회사는 다른 모듈(company)이라 id 만 둔다. 차고(depot) = 매일의 출발지. 근무 [shiftStart, shiftEnd] (V4, §4e · §4f-3). */
@Entity
@Table(name = "vehicle")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Vehicle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "vehicle_id")
    private Long id;

    @Column(name = "transporter_id", nullable = false)
    private Long transporterId;

    @Column(nullable = false, length = 20)
    private String plate;

    @Column(name = "capacity_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal capacityKg;

    @Column(name = "depot_lat", nullable = false)
    private Double depotLat;

    @Column(name = "depot_lng", nullable = false)
    private Double depotLng;

    /** 차고 출발 시각 */
    @Column(name = "shift_start", nullable = false)
    private LocalTime shiftStart;

    /** 처리시설 도착이 이 시각을 넘으면 안 된다 */
    @Column(name = "shift_end", nullable = false)
    private LocalTime shiftEnd;

    public static Vehicle of(Long transporterId, String plate, BigDecimal capacityKg, double depotLat, double depotLng) {
        Vehicle v = new Vehicle();
        v.transporterId = Objects.requireNonNull(transporterId);
        v.plate = Objects.requireNonNull(plate);
        v.capacityKg = Objects.requireNonNull(capacityKg).setScale(1);
        v.depotLat = depotLat;
        v.depotLng = depotLng;
        v.shiftStart = LocalTime.of(9, 0);
        v.shiftEnd = LocalTime.of(18, 0);
        return v;
    }

    /** 이 회사 소속 차량인가 (운반자 권한 검사). */
    public boolean belongsTo(Long companyId) {
        return companyId != null && companyId.equals(transporterId);
    }
}

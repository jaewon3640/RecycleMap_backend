package com.example.RecycleProject.dispatch.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.dispatch.DispatchStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 배차 = 차량 하나의 하루 운행 (docs/w4-api-contract.md §2).
 * 경로: 차고 → 정지점(seq 순) → 처리시설(processorId, 마지막 고정). 정지점 순서 · eta · 거리 · 적재량은 {@link #applyRoute} 만 바꾼다.
 * version = 낙관적 락. 정지점이 바뀔 때마다 updatedAt 이 바뀌어 version 이 오른다(자식만 바뀌어도 부모 version 이 오르게).
 */
@Entity
@Table(name = "dispatch")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Dispatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "dispatch_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;

    @Column(name = "dispatch_date", nullable = false)
    private LocalDate date;

    @Column(name = "processor_id", nullable = false)
    private Long processorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DispatchStatus status;

    @Column(name = "assigned_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal assignedKg;

    @Column(name = "total_meters", nullable = false)
    private long totalMeters;

    /** 처리시설 도착 (정지점이 없으면 null, §4f-4) */
    @Column(name = "processor_arrival")
    private LocalDateTime processorArrival;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "dispatch", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("seq asc")
    @BatchSize(size = 100)
    private List<RouteStop> stops = new ArrayList<>();

    /** 빈 배차 (PLANNED, 정지점 없음). */
    public static Dispatch plan(Vehicle vehicle, LocalDate date, Long processorId) {
        Dispatch d = new Dispatch();
        d.vehicle = Objects.requireNonNull(vehicle);
        d.date = Objects.requireNonNull(date);
        d.processorId = Objects.requireNonNull(processorId);
        d.status = DispatchStatus.PLANNED;
        d.assignedKg = BigDecimal.ZERO.setScale(1);
        d.totalMeters = 0;
        d.createdAt = Dispatches.now();
        d.updatedAt = d.createdAt;
        return d;
    }

    public List<RouteStop> getStops() {
        return Collections.unmodifiableList(stops);
    }

    /** seq 순 인계서 id */
    public List<Long> manifestIds() {
        return stops.stream().map(RouteStop::getManifestId).toList();
    }

    public boolean contains(Long manifestId) {
        return stops.stream().anyMatch(s -> s.getManifestId().equals(manifestId));
    }

    /** PLANNED 가 아니면 409 ILLEGAL_TRANSITION (계약 §2: CONFIRMED 이후 수정 불가). */
    public void checkEditable() {
        if (!status.isEditable()) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, status + " 배차는 수정할 수 없습니다.");
        }
    }

    /**
     * 정지점을 orderedManifestIds 순서(seq 1..n)로 맞추고 시간표를 적는다. 남는 정지점 행은 그대로 고쳐 쓰고(UPDATE),
     * 빠진 것만 지우고 새것만 넣는다 — route_stop.manifest_id UNIQUE 가 있어 같은 인계서를 지웠다 다시 넣지 않기 위해서다.
     * processorArrival 은 정지점이 없으면 null.
     */
    public void applyRoute(List<Long> orderedManifestIds, List<StopTime> times, BigDecimal assignedKg, long totalMeters,
                           LocalDateTime processorArrival) {
        checkEditable();
        if (orderedManifestIds.size() != times.size()) throw new IllegalArgumentException("ids/times size mismatch");
        Map<Long, RouteStop> existing = new HashMap<>();
        for (RouteStop s : stops) existing.put(s.getManifestId(), s);
        stops.removeIf(s -> !orderedManifestIds.contains(s.getManifestId()));
        for (int k = 0; k < orderedManifestIds.size(); k++) {
            Long manifestId = orderedManifestIds.get(k);
            RouteStop stop = existing.get(manifestId);
            if (stop == null) {
                stop = RouteStop.of(this, manifestId);
                stops.add(stop);
            }
            stop.place(k + 1, times.get(k));
        }
        stops.sort(Comparator.comparingInt(RouteStop::getSeq));
        this.assignedKg = assignedKg.setScale(1);
        this.totalMeters = totalMeters;
        this.processorArrival = orderedManifestIds.isEmpty() ? null : processorArrival;
        touch();
    }

    /** PLANNED → CONFIRMED. 인계서 전이(ASSIGNED)는 서비스가 같은 트랜잭션에서 manifestPort 로 한다. */
    public void confirm() {
        if (status != DispatchStatus.PLANNED) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, status + " → CONFIRMED 전이는 허용되지 않습니다.");
        }
        this.status = DispatchStatus.CONFIRMED;
        touch();
    }

    /** updatedAt 을 반드시 바꾼다(같은 시각이면 1µs 뒤로) → 엔티티가 dirty 가 되어 version 이 오른다. */
    private void touch() {
        LocalDateTime now = Dispatches.now();
        this.updatedAt = (updatedAt != null && !now.isAfter(updatedAt)) ? updatedAt.plusNanos(1_000) : now;
    }
}

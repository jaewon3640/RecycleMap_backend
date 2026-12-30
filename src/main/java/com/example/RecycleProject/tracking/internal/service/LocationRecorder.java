package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.dispatch.TrackingDispatchPort;
import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.domain.Position;
import com.example.RecycleProject.tracking.internal.domain.Tracks;
import com.example.RecycleProject.tracking.internal.repository.LocationPartitions;
import com.example.RecycleProject.tracking.internal.repository.LocationRepository;
import com.example.RecycleProject.tracking.internal.repository.PositionStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 위치 묶음 저장: DB 이력 → Redis 최신 위치. 같은 묶음을 몇 번 다시 처리해도 결과가 같다 (at-least-once 소비의 전제).
 * DB 가 먼저다: Redis 만 바뀌고 실패하면 지도에는 있는데 이력에는 없는 점이 생긴다.
 */
@Service
public class LocationRecorder {

    private final TrackingDispatchPort dispatchPort;
    private final LocationPartitions partitions;
    private final LocationRepository repository;
    private final PositionStore positionStore;
    private final Counter inserted;
    private final Counter duplicated;
    private final Timer delay;

    LocationRecorder(TrackingDispatchPort dispatchPort, LocationPartitions partitions, LocationRepository repository,
                     PositionStore positionStore, MeterRegistry metrics) {
        this.dispatchPort = dispatchPort;
        this.partitions = partitions;
        this.repository = repository;
        this.positionStore = positionStore;
        this.inserted = metrics.counter("tracking.location.inserted");
        this.duplicated = metrics.counter("tracking.location.duplicated");
        this.delay = Timer.builder("tracking.location.delay").description("수집 API 가 받은 시각 → Redis 반영")
                .publishPercentiles(0.5, 0.95, 0.99).distributionStatisticExpiry(Duration.ofMinutes(5)).register(metrics);
    }

    public void record(List<LocationPoint> points) {
        if (points.isEmpty()) return;
        partitions.ensureThrough(points.stream().map(p -> Tracks.dayOf(p.recordedAt())).max(LocalDate::compareTo).orElseThrow());
        Map<LocalDate, Map<Long, Long>> dispatches = dispatchIds(points);

        int rows = repository.insertIgnore(points, p -> dispatchId(dispatches, p));
        inserted.increment(rows);
        duplicated.increment(points.size() - rows);

        Map<Long, LocationPoint> latest = new HashMap<>(); // 차량마다 이 묶음에서 가장 새것만 Redis 로
        for (LocationPoint p : points) latest.merge(p.vehicleId(), p, (a, b) -> b.recordedAt().isAfter(a.recordedAt()) ? b : a);
        positionStore.updateIfNewer(latest.values().stream()
                .map(p -> new Position(p.vehicleId(), p.lat(), p.lng(), p.speedKmh(), p.heading(), p.recordedAt(), dispatchId(dispatches, p)))
                .toList());
        Instant done = Instant.now();
        for (LocationPoint p : points) delay.record(Duration.between(p.receivedAt(), done));
    }

    /** 날짜(점을 찍은 날, 서울) → 차량 → 그날의 CONFIRMED 배차. 묶음에 든 날짜 수만큼만 조회한다. */
    private Map<LocalDate, Map<Long, Long>> dispatchIds(Collection<LocationPoint> points) {
        Map<LocalDate, Map<Long, Long>> byDate = new HashMap<>();
        points.stream().collect(Collectors.groupingBy(p -> Tracks.dayOf(p.recordedAt()), Collectors.mapping(LocationPoint::vehicleId, Collectors.toSet())))
                .forEach((date, vehicleIds) -> byDate.put(date, dispatchPort.confirmedDispatchIds(vehicleIds, date)));
        return byDate;
    }

    private static Long dispatchId(Map<LocalDate, Map<Long, Long>> dispatches, LocationPoint p) {
        return dispatches.get(Tracks.dayOf(p.recordedAt())).get(p.vehicleId());
    }
}

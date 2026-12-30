package com.example.RecycleProject.tracking.internal.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 차량의 하루 경로 요약. 거리 · 최고 속도는 원본 점 전부로 계산하고, 경로 모양만 {@link #STEP} 마다 1점으로 줄인다. */
public record RouteSummary(long vehicleId, LocalDate date, int pointCount, double distanceKm, Instant firstAt, Instant lastAt,
                           Double maxSpeedKmh, List<TrackPoint> simplifiedPath) {

    static final Duration STEP = Duration.ofSeconds(30);

    /** points: 시각 오름차순, 1개 이상 */
    public static RouteSummary of(long vehicleId, LocalDate date, List<TrackPoint> points) {
        double km = 0;
        Double maxSpeed = null;
        List<TrackPoint> path = new ArrayList<>();
        TrackPoint before = null;
        for (TrackPoint p : points) {
            if (before != null) km += Tracks.km(before.lat(), before.lng(), p.lat(), p.lng());
            if (p.speedKmh() != null && (maxSpeed == null || p.speedKmh() > maxSpeed)) maxSpeed = p.speedKmh();
            if (path.isEmpty() || !p.recordedAt().isBefore(path.get(path.size() - 1).recordedAt().plus(STEP))) path.add(p);
            before = p;
        }
        if (path.get(path.size() - 1) != before) path.add(before); // 끝점은 간격과 상관없이 남긴다
        return new RouteSummary(vehicleId, date, points.size(), km, points.get(0).recordedAt(), before.recordedAt(), maxSpeed, path);
    }
}

package com.example.RecycleProject.tracking.internal.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RouteSummaryTest {

    private static final Instant START = Instant.parse("2026-12-20T00:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    @Test
    @DisplayName("5초 간격 121점(10분) → 30초마다 1점 = 21점, 거리와 최고 속도는 원본 전부로 계산")
    void thinsToThirtySeconds() {
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i <= 120; i++) points.add(new TrackPoint(START.plusSeconds(i * 5L), 37.5 + i * 0.001, 127.0, i == 7 ? 88.0 : 40.0));
        RouteSummary s = RouteSummary.of(1, DAY, points);
        assertThat(s.pointCount()).isEqualTo(121);
        assertThat(s.simplifiedPath()).hasSize(21);
        assertThat(s.simplifiedPath().get(1).recordedAt()).isEqualTo(START.plusSeconds(30));
        assertThat(s.distanceKm()).isCloseTo(0.12 * 111.195, within(0.01)); // 위도 0.12도
        assertThat(s.maxSpeedKmh()).isEqualTo(88.0);
        assertThat(s.firstAt()).isEqualTo(START);
        assertThat(s.lastAt()).isEqualTo(START.plusSeconds(600));
    }

    @Test
    @DisplayName("끝점은 30초가 안 돼도 남기고, 점이 하나면 거리 0 · 경로 1점")
    void keepsTheLastPoint() {
        TrackPoint a = new TrackPoint(START, 37.5, 127.0, null), b = new TrackPoint(START.plusSeconds(5), 37.6, 127.0, null);
        assertThat(RouteSummary.of(1, DAY, List.of(a, b)).simplifiedPath()).containsExactly(a, b);
        RouteSummary one = RouteSummary.of(1, DAY, List.of(a));
        assertThat(one.simplifiedPath()).containsExactly(a);
        assertThat(one.distanceKm()).isZero();
        assertThat(one.maxSpeedKmh()).isNull();
    }
}

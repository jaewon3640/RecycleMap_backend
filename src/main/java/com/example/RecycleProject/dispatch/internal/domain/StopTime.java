package com.example.RecycleProject.dispatch.internal.domain;

import java.time.LocalDateTime;
import java.util.Objects;

/** 정지점 하나의 시간표 (계약 §4e): 도착 → (대기) → 상차 시작 = eta → 출발. waitMinutes = 상차 시작 − 도착 (분). */
public record StopTime(LocalDateTime arrival, LocalDateTime serviceStart, LocalDateTime departure, int waitMinutes) {

    public StopTime {
        Objects.requireNonNull(arrival);
        Objects.requireNonNull(serviceStart);
        Objects.requireNonNull(departure);
        if (waitMinutes < 0) throw new IllegalArgumentException("waitMinutes must not be negative");
    }
}

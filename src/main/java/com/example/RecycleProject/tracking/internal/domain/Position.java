package com.example.RecycleProject.tracking.internal.domain;

import java.time.Instant;

/** 차량의 최신 위치 (Redis vehicle:pos:{id}) */
public record Position(long vehicleId, double lat, double lng, Double speedKmh, Double heading, Instant recordedAt, Long dispatchId) {
}

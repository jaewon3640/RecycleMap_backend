package com.example.RecycleProject.tracking.internal.domain;

import java.time.Instant;

/** 받아들인 위치 한 점. vehicle.location 토픽의 값(JSON)이기도 하다. receivedAt = 수집 API 가 받은 시각. */
public record LocationPoint(long vehicleId, Instant recordedAt, double lat, double lng, Double speedKmh, Double heading,
                            Instant receivedAt) {
}

package com.example.RecycleProject.tracking.internal.domain;

import java.time.Instant;

public record TrackPoint(Instant recordedAt, double lat, double lng, Double speedKmh) {
}

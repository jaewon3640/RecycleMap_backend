package com.example.RecycleProject.tracking.internal.dto;

import com.example.RecycleProject.dispatch.DispatchStatus;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.tracking.internal.domain.PointCheck;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 위치추적 · 관제 API 요청 · 응답 (docs/w7-api-contract.md §2). 필드 이름은 계약 그대로다. */
public final class TrackingDTO {

    private TrackingDTO() {
    }

    public record BatchRequest(Long vehicleId, List<PointCheck.Raw> points) {
    }

    public record BatchResult(int accepted, List<PointCheck.Rejected> rejected) {
    }

    public record PositionView(Long vehicleId, String plate, Long transporterId, double lat, double lng, Double speedKmh,
                               Double heading, OffsetDateTime recordedAt, Long dispatchId, boolean stale) {
    }

    public enum Source {
        RAW, SUMMARY
    }

    /** summary 는 source = SUMMARY 이고 요약이 있을 때만 (§3b-3) */
    public record TrackView(Long vehicleId, LocalDate date, Source source, List<PointView> points, SummaryView summary) {
    }

    public record PointView(OffsetDateTime recordedAt, double lat, double lng, Double speedKmh) {
    }

    public record SummaryView(int pointCount, BigDecimal distanceKm, OffsetDateTime firstAt, OffsetDateTime lastAt, Double maxSpeedKmh) {
    }

    public record ControlView(LocalDate date, List<DispatchView> dispatches) {
    }

    /** 경로 선 = depot → stops → processor (§3c-1) */
    public record DispatchView(Long dispatchId, Long vehicleId, String plate, DispatchStatus status, DepotView depot, List<StopView> stops,
                               ProcessorView processor) {
    }

    public record DepotView(Double lat, Double lng) {
    }

    public record ProcessorView(Long id, String name, Double lat, Double lng) {
    }

    public record StopView(int seq, Long manifestId, Double lat, Double lng, OffsetDateTime eta, ManifestStatus manifestStatus) {
    }
}

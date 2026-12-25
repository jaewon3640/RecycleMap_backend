package com.example.RecycleProject.dispatch.internal.dto;

import com.example.RecycleProject.dispatch.DispatchStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 차량 · 배차 API 요청 · 응답 (docs/w4-api-contract.md §4, §4b, §4c). 필드 이름은 계약 그대로다. */
public final class DispatchDTO {

    private DispatchDTO() {
    }

    // ── 요청 ──

    /** vehicleIds 생략(null) 시 모든 차량. */
    public record PlanRequest(LocalDate date, Long processorId, List<Long> vehicleIds) {
    }

    /** 빈 배차 만들기 (§4b-3) */
    public record CreateRequest(LocalDate date, Long vehicleId, Long processorId) {
    }

    /** seq 가 null 이면 cheapest insertion */
    public record AddStopRequest(Long manifestId, Integer seq, Long version) {
    }

    public record ConfirmRequest(Long version) {
    }

    // ── 응답 ──

    public record Ref(Long id, String name) {
    }

    public record Point(Double lat, Double lng) {
    }

    /** GET /api/vehicles 의 항목 */
    public record VehicleView(Long id, Ref transporter, String plate, BigDecimal capacityKg, Point depot) {
    }

    /** Dispatch.vehicle (§4c-1: depot 포함) */
    public record DispatchVehicle(Long id, String plate, BigDecimal capacityKg, Ref transporter, Point depot) {
    }

    public record StopView(int seq, Long manifestId, Ref emitter, Double lat, Double lng,
                           BigDecimal declaredKg, OffsetDateTime eta) {
    }

    public record ProcessorView(Long id, String name, Double lat, Double lng) {
    }

    /** Dispatch. stops 는 seq 순, 처리시설은 processor 로 따로(마지막 하차지). */
    public record DispatchView(Long id, LocalDate date, DispatchStatus status, Long version, DispatchVehicle vehicle,
                               BigDecimal assignedKg, long totalMeters, List<StopView> stops, ProcessorView processor) {
    }

    /** savingsOnlyMeters = 지역 탐색 전 거리 */
    public record PlanStats(long totalMeters, int vehicleCount, long elapsedMs, long savingsOnlyMeters) {
    }

    public record PlanResult(LocalDate date, List<DispatchView> dispatches, List<Long> unassigned, PlanStats stats) {
    }
}

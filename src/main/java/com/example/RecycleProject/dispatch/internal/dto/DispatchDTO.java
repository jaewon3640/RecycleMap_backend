package com.example.RecycleProject.dispatch.internal.dto;

import com.example.RecycleProject.dispatch.DispatchStatus;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

/** 차량 · 배차 API 요청 · 응답 (docs/w4-api-contract.md §4, §4b, §4c, §4e, §4f). 필드 이름은 계약 그대로다. */
public final class DispatchDTO {

    private DispatchDTO() {
    }

    // ── 요청 ──

    /** vehicleIds 생략(null) 시 모든 차량. timeWindows 생략(null) = true, false 면 시간창 무시 (§4e, 비교 실험용). */
    public record PlanRequest(LocalDate date, Long processorId, List<Long> vehicleIds, Boolean timeWindows) {

        public boolean useTimeWindows() {
            return timeWindows == null || timeWindows;
        }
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

    /** 수거 시간창 "HH:mm" (회사 기본값을 채운 실제 값) */
    public record Window(@JsonFormat(pattern = "HH:mm") LocalTime open, @JsonFormat(pattern = "HH:mm") LocalTime close) {
    }

    /** GET /api/vehicles 의 항목 (§4e: shiftStart · shiftEnd "HH:mm") */
    public record VehicleView(Long id, Ref transporter, String plate, BigDecimal capacityKg, Point depot,
                              @JsonFormat(pattern = "HH:mm") LocalTime shiftStart,
                              @JsonFormat(pattern = "HH:mm") LocalTime shiftEnd) {
    }

    /** Dispatch.vehicle (§4c-1: depot 포함) */
    public record DispatchVehicle(Long id, String plate, BigDecimal capacityKg, Ref transporter, Point depot) {
    }

    /** eta = serviceStart (§4e). arrival → (waitMinutes 대기) → serviceStart → departure */
    public record StopView(int seq, Long manifestId, Ref emitter, Double lat, Double lng,
                           BigDecimal declaredKg, OffsetDateTime eta,
                           OffsetDateTime arrival, OffsetDateTime serviceStart, OffsetDateTime departure,
                           Window window, Integer waitMinutes) {
    }

    public record ProcessorView(Long id, String name, Double lat, Double lng) {
    }

    /** Dispatch. stops 는 seq 순, 처리시설은 processor 로 따로(마지막 하차지). processorArrival: 정지점이 없으면 null (§4f-4). */
    public record DispatchView(Long id, LocalDate date, DispatchStatus status, Long version, DispatchVehicle vehicle,
                               BigDecimal assignedKg, long totalMeters, List<StopView> stops, ProcessorView processor,
                               OffsetDateTime processorArrival) {
    }

    /**
     * savingsOnlyMeters = 지역 탐색 전 거리. *WithoutTw = 같은 입력을 시간창 없이 돌린 결과 ("시간 제약의 비용", §4e).
     * waitMinutes = 만든 배차의 정지점 대기 합. unassignedCount* = 미배정 건수 (§4f-5).
     */
    public record PlanStats(long totalMeters, int vehicleCount, long elapsedMs, long savingsOnlyMeters,
                            int vehicleCountWithoutTw, long totalMetersWithoutTw, long waitMinutes,
                            int unassignedCount, int unassignedCountWithoutTw) {
    }

    public record PlanResult(LocalDate date, List<DispatchView> dispatches, List<Long> unassigned, PlanStats stats) {
    }
}

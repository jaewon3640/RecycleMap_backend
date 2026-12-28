package com.example.RecycleProject.manifest.internal.dto;

import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.manifest.ManifestDetailView;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ManifestSummary;
import com.example.RecycleProject.manifest.ManifestSummary.CompanyRef;
import com.example.RecycleProject.manifest.internal.domain.Allocation;
import com.example.RecycleProject.manifest.internal.domain.HistoryKind;
import com.example.RecycleProject.manifest.internal.domain.WeighingSource;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

/** 인계서 API 요청·응답 (docs/w3-api-contract.md §4). 필드 이름은 계약 그대로다. */
public final class ManifestDTO {

    private ManifestDTO() {
    }

    // ── 요청 ──
    /**
     * pickupDate · windowOpen · windowClose("HH:mm") · serviceMinutes 는 선택 (w4 §4e · §4f). 빈 값은 배출 회사 기본값.
     * serviceMinutes 는 소수를 400 으로 막으려고 BigDecimal 로 받는다(정수 필드면 Jackson 이 1.5 → 1 로 바꿔 버린다).
     */
    public record CreateRequest(Long wasteTypeId, BigDecimal declaredKg, Long processorId, String memo,
                                LocalDate pickupDate,
                                @JsonFormat(pattern = "HH:mm") LocalTime windowOpen,
                                @JsonFormat(pattern = "HH:mm") LocalTime windowClose,
                                BigDecimal serviceMinutes) {

        /** W3 형식 (수거 조건 없이) */
        public CreateRequest(Long wasteTypeId, BigDecimal declaredKg, Long processorId, String memo) {
            this(wasteTypeId, declaredKg, processorId, memo, null, null, null, null);
        }
    }

    public record TransitionRequest(ManifestStatus to, String memo, Long transporterId, Long version) {
    }

    /** weighedAt 은 선택 (없으면 서버 현재 시각, 미래면 400) — 계약 §4b-4 */
    public record WeighingRequest(BigDecimal grossKg, BigDecimal tareKg, OffsetDateTime weighedAt, Long version) {
    }

    // ── 응답 ──  (Summary · CompanyRef 는 배차 모듈도 쓰므로 공개 패키지의 ManifestSummary 에 있다)
    public record ActorRef(Long id, String name) {
    }

    /** allocation 이 PROPORTIONAL 이면 netKg 는 트럭 전체(truckNetKg = gross - tare) 중 이 인계서 몫이다 (mqtt §5c-3). */
    public record WeighingView(BigDecimal grossKg, BigDecimal tareKg, BigDecimal netKg,
                               OffsetDateTime weighedAt, WeighingSource source, Long scaleId,
                               Allocation allocation, BigDecimal truckNetKg) {
    }

    public record HistoryView(ManifestStatus from, ManifestStatus to, ActorRef actor, OffsetDateTime at, String memo,
                              HistoryKind kind) {
    }

    /** ManifestDetail = ManifestSummary + version · memo · weighing · history · allowedTransitions · canWeigh */
    public record Detail(Long id, ManifestStatus status, WasteTypeView wasteType,
                         CompanyRef emitter, CompanyRef transporter, CompanyRef processor,
                         BigDecimal declaredKg, BigDecimal netKg,
                         OffsetDateTime createdAt, OffsetDateTime updatedAt,
                         Long version, String memo, WeighingView weighing, List<HistoryView> history,
                         List<ManifestStatus> allowedTransitions, boolean canWeigh,
                         LocalDate pickupDate, ManifestSummary.Window window, int serviceMinutes) implements ManifestDetailView {
    }

    /** 목록: 마지막 페이지면 nextCursor = null (계약 §4b-5) */
    public record Page(List<ManifestSummary> items, String nextCursor) {
    }
}

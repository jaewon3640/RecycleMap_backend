package com.example.RecycleProject.manifest.internal.dto;

import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.internal.domain.WeighingSource;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** 인계서 API 요청·응답 (docs/w3-api-contract.md §4). 필드 이름은 계약 그대로다. */
public final class ManifestDTO {

    private ManifestDTO() {
    }

    // ── 요청 ──
    public record CreateRequest(Long wasteTypeId, BigDecimal declaredKg, Long processorId, String memo) {
    }

    public record TransitionRequest(ManifestStatus to, String memo, Long transporterId, Long version) {
    }

    /** weighedAt 은 선택 (없으면 서버 현재 시각, 미래면 400) — 계약 §4b-4 */
    public record WeighingRequest(BigDecimal grossKg, BigDecimal tareKg, OffsetDateTime weighedAt, Long version) {
    }

    // ── 응답 ──
    public record CompanyRef(Long id, String name) {
    }

    public record ActorRef(Long id, String name) {
    }

    public record Summary(Long id, ManifestStatus status, WasteTypeView wasteType,
                          CompanyRef emitter, CompanyRef transporter, CompanyRef processor,
                          BigDecimal declaredKg, BigDecimal netKg,
                          OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    public record WeighingView(BigDecimal grossKg, BigDecimal tareKg, BigDecimal netKg,
                               OffsetDateTime weighedAt, WeighingSource source, Long scaleId) {
    }

    public record HistoryView(ManifestStatus from, ManifestStatus to, ActorRef actor, OffsetDateTime at, String memo) {
    }

    /** ManifestDetail = ManifestSummary + version · memo · weighing · history · allowedTransitions · canWeigh */
    public record Detail(Long id, ManifestStatus status, WasteTypeView wasteType,
                         CompanyRef emitter, CompanyRef transporter, CompanyRef processor,
                         BigDecimal declaredKg, BigDecimal netKg,
                         OffsetDateTime createdAt, OffsetDateTime updatedAt,
                         Long version, String memo, WeighingView weighing, List<HistoryView> history,
                         List<ManifestStatus> allowedTransitions, boolean canWeigh) {
    }

    /** 목록: 마지막 페이지면 nextCursor = null (계약 §4b-5) */
    public record Page(List<Summary> items, String nextCursor) {
    }
}

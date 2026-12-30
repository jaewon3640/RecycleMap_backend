package com.example.RecycleProject.discrepancy.internal.dto;

import com.example.RecycleProject.discrepancy.internal.domain.ClaimStatus;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyMethod;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyStatus;
import com.example.RecycleProject.discrepancy.internal.domain.RunStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** 계근 대사 · SPC · 클레임 API 요청·응답 (docs/w6-api-contract.md §3, §4, §4b, §4c). 필드 이름은 계약 그대로다. */
public final class DiscrepancyDTO {

    private DiscrepancyDTO() {
    }

    // ── 요청 ──
    public record MemoRequest(String memo) {
    }

    public record ClaimRequest(Long discrepancyId, BigDecimal claimedKg, String reason) {
    }

    // ── 응답 ──
    public record PageView<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

        public static <T> PageView<T> of(List<T> items, int page, int size, long total) {
            return new PageView<>(items, page, size, total, (int) ((total + size - 1) / size));
        }
    }

    public record RunResult(long runId, String period, RunStatus status, int manifestCount, int discrepancyCount, boolean rerun) {
    }

    /** 실행 기록 1행 (discrepancy_run). 실행 응답 RunResult 와 달리 식별자 이름이 id 다 (계약 §4c-4). */
    public record RunView(long id, String period, RunStatus status, BigDecimal tolerance, int baselineN, int manifestCount,
                          int discrepancyCount, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record DiscrepancyView(long id, long manifestId, long generatorId, String generatorName, String period,
                                  BigDecimal declaredKg, BigDecimal netKg, BigDecimal errorRate, DiscrepancyMethod method,
                                  DiscrepancyStatus status, OffsetDateTime detectedAt, long runId, String dismissMemo) {
    }

    /** expectedAdjustAmount: 수락하면 원장에 쓸 금액(원). settlementPeriod: 그 인계서 CHARGE 원장의 기간. 둘 다 정산 전이면 null.
     * expectedSettlementPeriod: 정산에 들어갈 달 = PROCESSED 된 달. 처리 전이면 null, 정산됐으면 settlementPeriod 와 같다 (계약 §4c-9). */
    public record ClaimView(Long id, Long discrepancyId, long manifestId, Long generatorId, String generatorName,
                            BigDecimal declaredKg, BigDecimal netKg, BigDecimal errorRate, DiscrepancyMethod method,
                            BigDecimal claimedKg, String reason, ClaimStatus status, Long expectedAdjustAmount, String settlementPeriod,
                            String expectedSettlementPeriod,
                            Long decidedBy, OffsetDateTime decidedAt, String decisionMemo, Long adjustLedgerId,
                            Long createdBy, OffsetDateTime createdAt, Long version) {
    }

    public record BaselineView(int n, BigDecimal centerLine, BigDecimal sigma, BigDecimal ucl, BigDecimal lcl) {
    }

    public record ChartPoint(long manifestId, OffsetDateTime measuredAt, BigDecimal errorRate, boolean rule1, boolean rule2,
                             boolean inBaseline) {
    }

    public record ChartView(long generatorId, BaselineView baseline, List<ChartPoint> points) {
    }

    /** baselineCount: 지금까지의 대상 건수(모든 달). baselineReady: 그 수가 기준 건수(baseline-n) 이상이라 SPC 로 판정할 수 있다. */
    public record SummaryRow(long generatorId, String name, int points, int rule1Count, int rule2Count, int fixedCount,
                             boolean baselineReady, int baselineCount) {
    }
}

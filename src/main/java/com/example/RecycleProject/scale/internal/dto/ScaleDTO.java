package com.example.RecycleProject.scale.internal.dto;

import com.example.RecycleProject.manifest.ManifestSummary;
import com.example.RecycleProject.manifest.WeighedShare;
import com.example.RecycleProject.scale.internal.domain.PendingReason;
import com.example.RecycleProject.scale.internal.domain.PendingStatus;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** 계근기 API 요청 · 응답 (docs/mqtt-api-contract.md §3, §5b ~ §5d). 필드 이름은 계약 그대로다. */
public final class ScaleDTO {

    private ScaleDTO() {
    }

    // ── 요청 ──
    /** grossKg · tareKg 는 트럭 값. 비우면 보류 행의 값을 쓴다 (INVALID_PAYLOAD 는 필수). */
    public record ResolveRequest(List<Long> manifestIds, BigDecimal grossKg, BigDecimal tareKg) {
    }

    public record DiscardRequest(String memo) {
    }

    // ── 응답 ──
    public enum ScaleStatus {
        ACTIVE, INACTIVE
    }

    public record ScaleView(Long id, Long processorId, String name, ScaleStatus status) {
    }

    /**
     * result 는 받은 순간의 결과라 바뀌지 않는다. 수동 매칭되면 PENDING 그대로 두고 pendingStatus 와 allocations 가 채워진다 (§5d-3).
     * manifestIds: 계근이 붙은 인계서, LATE_IGNORED 면 경고를 남긴 인계서.
     */
    public record FeedItem(String messageId, Long scaleId, String plate, BigDecimal netKg,
                           OffsetDateTime measuredAt, OffsetDateTime receivedAt, ReadingResult result,
                           List<Long> manifestIds, List<WeighedShare> allocations,
                           Long pendingId, PendingStatus pendingStatus, PendingReason reason) {
    }

    public record FeedPage(List<FeedItem> items, String nextCursor) {
    }

    public record PendingItem(Long id, String messageId, Long processorId, Long scaleId, String plate,
                              BigDecimal grossKg, BigDecimal tareKg, OffsetDateTime measuredAt,
                              PendingReason reason, String rawPayload, PendingStatus status,
                              List<Long> resolvedManifestIds, Long resolvedBy, OffsetDateTime resolvedAt, String memo,
                              OffsetDateTime createdAt, List<ManifestSummary> candidates) {
    }

    public record PendingPage(List<PendingItem> items, String nextCursor) {
    }
}

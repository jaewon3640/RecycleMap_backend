package com.example.RecycleProject.scale.internal.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 보류 큐의 한 행 (pending_reading). */
public record PendingReading(Long id, String messageId, Long processorId, Long scaleId, String plate,
                             BigDecimal grossKg, BigDecimal tareKg, LocalDateTime measuredAt,
                             PendingReason reason, String rawPayload, PendingStatus status, String memo,
                             Long resolvedBy, LocalDateTime resolvedAt, LocalDateTime createdAt) {
}

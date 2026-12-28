package com.example.RecycleProject.discrepancy.internal.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** weighing_discrepancy 한 행. */
public record Discrepancy(long id, long manifestId, long generatorId, String period, BigDecimal declaredKg, BigDecimal netKg,
                          BigDecimal errorRate, DiscrepancyMethod method, DiscrepancyStatus status, LocalDateTime detectedAt,
                          long runId, String dismissMemo) {
}

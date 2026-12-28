package com.example.RecycleProject.manifest;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 계근기가 단 트럭 한 대의 값. gross · tare 는 검증된 값(0 이상, tare ≤ gross, 소수 1자리)이어야 한다.
 * scaleId 는 등록된 계근기가 아니면 null (weighing.scale_id 는 FK).
 */
public record ScaleWeighing(String messageId, Long processorId, Long scaleId, BigDecimal grossKg, BigDecimal tareKg,
                            LocalDateTime weighedAt) {
}

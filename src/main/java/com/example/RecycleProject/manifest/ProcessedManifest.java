package com.example.RecycleProject.manifest;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 처리가 끝난(PROCESSED) 인계서의 정산용 정보. processedAt 은 서울 시각, netKg 는 계근 결과. */
public record ProcessedManifest(Long id, Long emitterId, Long transporterId, Long processorId, Long wasteTypeId,
                                BigDecimal netKg, LocalDateTime processedAt) {
}

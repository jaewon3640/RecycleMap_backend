package com.example.RecycleProject.manifest;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 계근 대사 대상 인계서. netKg 는 이 인계서에 할당된 계근 무게, weighedAt 은 서울 시각. */
public record WeighedManifest(Long id, Long emitterId, BigDecimal declaredKg, BigDecimal netKg, LocalDateTime weighedAt) {
}

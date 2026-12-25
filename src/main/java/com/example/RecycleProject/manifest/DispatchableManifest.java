package com.example.RecycleProject.manifest;

import java.math.BigDecimal;

/** 배차 모듈에 넘기는 인계서 정보 (엔티티는 manifest.internal 밖으로 나가지 않는다). 수거 지점 = 배출 회사 위치. */
public record DispatchableManifest(Long id, Long emitterId, Long processorId, BigDecimal declaredKg, ManifestStatus status) {
}

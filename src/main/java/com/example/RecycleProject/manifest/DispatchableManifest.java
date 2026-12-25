package com.example.RecycleProject.manifest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 배차 모듈에 넘기는 인계서 정보 (엔티티는 manifest.internal 밖으로 나가지 않는다). 수거 지점 = 배출 회사 위치.
 * pickupDate: null = 날짜 무관. windowOpen · windowClose · serviceMinutes: 배출 회사 기본값을 채운 실제 값 (w4 §4e).
 */
public record DispatchableManifest(Long id, Long emitterId, Long processorId, BigDecimal declaredKg, ManifestStatus status,
                                   LocalDate pickupDate, LocalTime windowOpen, LocalTime windowClose, int serviceMinutes) {
}

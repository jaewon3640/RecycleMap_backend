package com.example.RecycleProject.company;

import java.time.LocalTime;

/**
 * 배출 회사의 기본 수거 시간창 · 상차 시간 (docs/w4-api-contract.md §4e). 인계서에 값이 없으면 이것을 쓴다.
 * 기본 09:00 ~ 18:00, 15분 (V4 기본값).
 */
public record PickupDefaults(Long companyId, LocalTime windowOpen, LocalTime windowClose, int serviceMinutes) {
}

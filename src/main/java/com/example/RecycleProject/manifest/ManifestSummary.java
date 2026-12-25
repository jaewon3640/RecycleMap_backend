package com.example.RecycleProject.manifest;

import com.example.RecycleProject.catalog.WasteTypeView;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;

/**
 * 인계서 요약 (docs/w3-api-contract.md §4 ManifestSummary). 필드 이름은 계약 그대로다.
 * 인계서 목록과 배차 모듈의 미배정 목록(w4 §4b-1)이 같은 형식을 쓰므로 공개 패키지에 둔다.
 * transporter 는 배정 전 null, netKg 는 계근 전 null.
 * pickupDate · window · serviceMinutes (w4 §4e): window · serviceMinutes 는 배출 회사 기본값을 채운 실제 값, pickupDate 는 null = 날짜 무관.
 */
public record ManifestSummary(Long id, ManifestStatus status, WasteTypeView wasteType,
                              CompanyRef emitter, CompanyRef transporter, CompanyRef processor,
                              BigDecimal declaredKg, BigDecimal netKg,
                              OffsetDateTime createdAt, OffsetDateTime updatedAt,
                              LocalDate pickupDate, Window window, int serviceMinutes) {

    public record CompanyRef(Long id, String name) {
    }

    /** 수거 시간창 "HH:mm" */
    public record Window(@JsonFormat(pattern = "HH:mm") LocalTime open, @JsonFormat(pattern = "HH:mm") LocalTime close) {
    }
}

package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.company.PickupDefaults;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 인계서의 실제 수거 조건 = 인계서 값, 빈 칸은 배출 회사 기본값 (docs/w4-api-contract.md §4e · §4f-1).
 * 배출 회사 기본값을 못 읽으면 V4 기본값(09:00~18:00, 15분).
 */
public record Pickup(LocalDate date, LocalTime open, LocalTime close, int serviceMinutes) {

    public static final LocalTime DEFAULT_OPEN = LocalTime.of(9, 0);
    public static final LocalTime DEFAULT_CLOSE = LocalTime.of(18, 0);
    public static final int DEFAULT_SERVICE_MINUTES = 15;

    public static Pickup of(LocalDate date, LocalTime open, LocalTime close, Integer serviceMinutes, PickupDefaults defaults) {
        return new Pickup(date,
                open != null ? open : (defaults != null ? defaults.windowOpen() : DEFAULT_OPEN),
                close != null ? close : (defaults != null ? defaults.windowClose() : DEFAULT_CLOSE),
                serviceMinutes != null ? serviceMinutes : (defaults != null ? defaults.serviceMinutes() : DEFAULT_SERVICE_MINUTES));
    }

    public static Pickup of(Manifest m, PickupDefaults emitterDefaults) {
        return of(m.getPickupDate(), m.getWindowOpen(), m.getWindowClose(), m.getServiceMinutes(), emitterDefaults);
    }
}

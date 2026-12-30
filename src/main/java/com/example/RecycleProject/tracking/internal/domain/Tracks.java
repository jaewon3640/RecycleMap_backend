package com.example.RecycleProject.tracking.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/** 위치추적 모듈 공통 값 규칙: DB 의 시각과 "그날" 은 Asia/Seoul. */
public final class Tracks {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final double EARTH_RADIUS_KM = 6371.0;

    private Tracks() {
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    public static LocalDateTime toLocal(Instant at) {
        return LocalDateTime.ofInstant(at, ZONE);
    }

    public static Instant toInstant(LocalDateTime at) {
        return at.atZone(ZONE).toInstant();
    }

    public static OffsetDateTime toOffset(Instant at) {
        return at.atZone(ZONE).toOffsetDateTime();
    }

    public static LocalDate dayOf(Instant at) {
        return toLocal(at).toLocalDate();
    }

    public static LocalDate parseDate(String date) {
        if (date == null || date.isBlank()) throw invalid("date 는 필수입니다.");
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw invalid("date 는 yyyy-MM-dd 형식입니다.");
        }
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_INPUT, message);
    }

    /** 두 점의 직선거리 (하버사인) */
    public static double km(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}

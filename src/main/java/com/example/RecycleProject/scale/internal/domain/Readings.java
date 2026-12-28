package com.example.RecycleProject.scale.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** 계근기 모듈 공통 값 규칙: 시각은 Asia/Seoul, 무게는 kg 소수 1자리 (decimal(10,1)). */
public final class Readings {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    public static final int MAX_MEMO = 500;

    private Readings() {
    }

    /** DB datetime(6) 과 같은 마이크로초까지. */
    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE).truncatedTo(ChronoUnit.MICROS);
    }

    public static OffsetDateTime toOffset(LocalDateTime at) {
        return at == null ? null : at.atZone(ZONE).toOffsetDateTime();
    }

    /** 컬럼에 반올림 없이 들어가는 값인가. 자릿수만 보므로 1e400000000 같은 값도 펼치지 않는다. */
    public static boolean isStorableKg(BigDecimal value) {
        if (value == null) return false;
        BigDecimal v = value.stripTrailingZeros();
        return v.scale() <= 1 && (long) v.precision() - v.scale() <= 9;
    }

    /** 요청 본문의 무게: 필수 · 0 이상 · 소수 1자리까지. 아니면 400. */
    public static BigDecimal kg(BigDecimal value, String field) {
        if (value == null) throw invalid(field + " 는 필수입니다.");
        if (value.signum() < 0) throw invalid(field + " 는 음수일 수 없습니다.");
        if (!isStorableKg(value)) throw invalid(field + " 는 소수 1자리까지, 정수부 9자리까지입니다.");
        return value.setScale(1);
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_INPUT, message);
    }
}

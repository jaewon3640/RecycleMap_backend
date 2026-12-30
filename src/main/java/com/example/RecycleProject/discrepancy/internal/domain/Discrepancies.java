package com.example.RecycleProject.discrepancy.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.regex.Pattern;

/** 계근 대사 모듈 공통 값 규칙: 시각은 Asia/Seoul, 기간은 "YYYY-MM", 틀린 값은 400 INVALID_INPUT. */
public final class Discrepancies {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    public static final int MAX_TEXT = 500;
    public static final int CLAIMED_KG_SCALE = 3;
    private static final BigDecimal MAX_CLAIMED_KG = new BigDecimal("999999999.999");
    private static final Pattern PERIOD = Pattern.compile("[0-9]{4}-(0[1-9]|1[0-2])");

    private Discrepancies() {
    }

    /** DB datetime(6) 과 같은 마이크로초까지. */
    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE).truncatedTo(ChronoUnit.MICROS);
    }

    public static YearMonth currentPeriod() {
        return YearMonth.now(ZONE);
    }

    /** DB(서울 시각) → ISO-8601 +09:00 */
    public static OffsetDateTime toOffset(LocalDateTime at) {
        return at == null ? null : at.atZone(ZONE).toOffsetDateTime();
    }

    /** 없음 · 형식 오류 · 미래 달은 400. 잡 실행과 조회가 같은 규칙이다 (계약 §4c-5). */
    public static YearMonth period(String value, String field) {
        if (value == null || !PERIOD.matcher(value).matches()) throw invalid(field + " 는 YYYY-MM 형식이어야 합니다.");
        YearMonth period = YearMonth.parse(value);
        if (period.isAfter(currentPeriod())) throw invalid(field + " 는 미래 달일 수 없습니다.");
        return period;
    }

    /** 생략 · 빈 값이면 null (조건 없음). */
    public static YearMonth optionalPeriod(String value, String field) {
        return isBlank(value) ? null : period(value, field);
    }

    /** 생략 · 빈 값이면 null, 없는 값이면 400. */
    public static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        if (isBlank(value)) return null;
        return Arrays.stream(type.getEnumConstants()).filter(e -> e.name().equals(value)).findFirst()
                .orElseThrow(() -> invalid(field + " 값 '" + value + "' 은(는) 유효하지 않습니다."));
    }

    public static String requiredText(String value, String field) {
        if (isBlank(value)) throw invalid(field + " 는 필수입니다.");
        return optionalText(value, field);
    }

    public static String optionalText(String value, String field) {
        if (value != null && value.length() > MAX_TEXT) throw invalid(field + " 는 " + MAX_TEXT + "자 이하입니다.");
        return value;
    }

    /** 0 초과, 소수 3자리까지. 더 긴 소수는 조용히 자르지 않고 거절한다. */
    public static BigDecimal claimedKg(BigDecimal value) {
        if (value == null) throw invalid("claimedKg 는 필수입니다.");
        if (value.signum() <= 0) throw invalid("claimedKg 는 0보다 커야 합니다.");
        if (value.compareTo(MAX_CLAIMED_KG) > 0) throw invalid("claimedKg 가 너무 큽니다.");
        if (value.stripTrailingZeros().scale() > CLAIMED_KG_SCALE) throw invalid("claimedKg 는 소수 " + CLAIMED_KG_SCALE + "자리까지입니다.");
        return value.setScale(CLAIMED_KG_SCALE);
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_INPUT, message);
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

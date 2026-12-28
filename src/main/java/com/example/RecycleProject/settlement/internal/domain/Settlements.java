package com.example.RecycleProject.settlement.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

/** 정산 모듈 공통 값 규칙: 시각은 Asia/Seoul, 기간은 "YYYY-MM", 금액은 원 단위 정수 (계약 §0). */
public final class Settlements {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    public static final int MAX_MEMO = 500;
    /** 한 건 금액 · 단가의 상한 (약 10조 원). 자릿수를 잘못 넣은 요청과 long 합계 넘침을 막는다. */
    private static final BigDecimal MAX_WON = new BigDecimal("9999999999999");
    private static final BigDecimal KG_PER_TON = new BigDecimal("1000");
    private static final Pattern PERIOD = Pattern.compile("[0-9]{4}-(0[1-9]|1[0-2])");

    private Settlements() {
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

    /** 금액 = round(netKg / 1000 × pricePerTon), HALF_UP. 반올림은 마지막에 한 번만 한다 (곱한 뒤 나눈다). */
    public static long amount(BigDecimal netKg, long pricePerTon) {
        return netKg.multiply(BigDecimal.valueOf(pricePerTon))
                .divide(KG_PER_TON, 0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    /** "YYYY-MM" 이 아니면 400 INVALID_INPUT. */
    public static YearMonth period(String value, String field) {
        if (value == null || !PERIOD.matcher(value).matches()) {
            throw invalid(field + " 는 YYYY-MM 형식이어야 합니다.");
        }
        return YearMonth.parse(value);
    }

    /** 원 단위 정수. 소수를 조용히 버리지 않고 400 으로 거절한다. */
    public static long won(BigDecimal value, String field) {
        if (value == null) throw invalid(field + " 는 필수입니다.");
        if (value.abs().compareTo(MAX_WON) > 0) throw invalid(field + " 가 너무 큽니다.");
        if (value.stripTrailingZeros().scale() > 0) throw invalid(field + " 는 원 단위 정수여야 합니다.");
        return value.longValueExact();
    }

    public static String memo(String memo) {
        if (memo != null && memo.length() > MAX_MEMO) throw invalid("memo 는 " + MAX_MEMO + "자 이하입니다.");
        return memo;
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_INPUT, message);
    }
}

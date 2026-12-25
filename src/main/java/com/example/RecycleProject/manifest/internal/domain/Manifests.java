package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** 인계서 모듈 공통 값 규칙: 시각은 Asia/Seoul, 무게는 kg 소수 1자리. */
public final class Manifests {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    /** decimal(10,1) 의 최댓값 */
    private static final BigDecimal MAX_KG = new BigDecimal("999999999.9");

    private Manifests() {
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    /** DB(서울 시각) → ISO-8601 +09:00 */
    public static OffsetDateTime toOffset(LocalDateTime at) {
        return at == null ? null : at.atZone(ZONE).toOffsetDateTime();
    }

    /** 요청 시각(어느 offset 이든) → 서울 시각 */
    public static LocalDateTime toLocal(OffsetDateTime at) {
        return at.atZoneSameInstant(ZONE).toLocalDateTime();
    }

    /** 필수 · 0 이상 · 소수 1자리까지. 아니면 400 INVALID_INPUT. */
    public static BigDecimal kg(BigDecimal value, String field) {
        if (value == null) throw invalid(field + " 는 필수입니다.");
        if (value.signum() < 0) throw invalid(field + " 는 음수일 수 없습니다.");
        if (value.stripTrailingZeros().scale() > 1) throw invalid(field + " 는 소수 1자리까지입니다.");
        if (value.compareTo(MAX_KG) > 0) throw invalid(field + " 가 너무 큽니다.");
        return value.setScale(1);
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_INPUT, message);
    }
}

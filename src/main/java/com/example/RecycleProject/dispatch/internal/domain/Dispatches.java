package com.example.RecycleProject.dispatch.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** 배차 모듈 공통 값 규칙: 시각은 Asia/Seoul (인계서 모듈과 같은 규칙). */
public final class Dispatches {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    private Dispatches() {
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    /** DB(서울 시각) → ISO-8601 +09:00 */
    public static OffsetDateTime toOffset(LocalDateTime at) {
        return at == null ? null : at.atZone(ZONE).toOffsetDateTime();
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_INPUT, message);
    }
}

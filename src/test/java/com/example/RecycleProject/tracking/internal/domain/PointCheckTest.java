package com.example.RecycleProject.tracking.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.tracking.internal.domain.PointCheck.Raw;
import com.example.RecycleProject.tracking.internal.domain.PointCheck.Rejected;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import static com.example.RecycleProject.tracking.internal.domain.RejectReason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 점 단위 검증 규칙 (docs/w7-api-contract.md §2-1, §3b-4~6) */
class PointCheckTest {

    private static final Instant NOW = Instant.parse("2026-12-30T03:00:00Z");

    @Test
    @DisplayName("위도 ±90 · 경도 ±180 · 속도 0 · 방향 0~360 은 경계까지 받고, 벗어나면 OUT_OF_RANGE")
    void ranges() {
        assertThat(check(point(0, 90, 180, 0.0, 360.0), point(1, -90, -180, null, 0.0)).rejected()).isEmpty();
        assertThat(reasons(point(0, 90.0001, 0, null, null), point(1, -90.0001, 0, null, null), point(2, 0, 180.0001, null, null),
                point(3, 0, -180.0001, null, null), point(4, 0, 0, -0.1, null), point(5, 0, 0, null, -0.1), point(6, 0, 0, null, 360.1),
                point(7, Double.NaN, 0, null, null), point(8, 0, 0, Double.POSITIVE_INFINITY, null)))
                .hasSize(9).containsOnly(OUT_OF_RANGE);
    }

    @Test
    @DisplayName("미래는 정확히 1분까지, 과거는 정확히 24시간까지 받는다")
    void times() {
        PointCheck check = check(at(Duration.ofMinutes(1)), at(Duration.ofMinutes(1).plusMillis(1)),
                at(Duration.ofHours(-24)), at(Duration.ofHours(-24).minusMillis(1)));
        assertThat(check.rejected()).containsExactly(new Rejected(1, FUTURE), new Rejected(3, TOO_OLD));
        assertThat(check.accepted()).hasSize(2);
    }

    @Test
    @DisplayName("같은 시각은 두 번째부터 중복. 거절된 점과 시각이 같은 것은 중복이 아니다")
    void duplicates() {
        assertThat(check(point(0, 1, 1, null, null), point(0, 2, 2, null, null), point(0, 3, 3, null, null)).rejected())
                .containsExactly(new Rejected(1, DUPLICATE_IN_BATCH), new Rejected(2, DUPLICATE_IN_BATCH));
        PointCheck check = check(point(0, 91, 1, null, null), point(0, 2, 2, null, null));
        assertThat(check.rejected()).containsExactly(new Rejected(0, OUT_OF_RANGE));
        assertThat(check.accepted()).extracting(LocationPoint::lat).containsExactly(2.0);
    }

    @Test
    @DisplayName("같은 순간이면 표기(시간대)나 밀리초 아래가 달라도 중복이다 (DB 가 DATETIME(3))")
    void sameInstant() {
        OffsetDateTime seoul = NOW.atOffset(ZoneOffset.ofHours(9));
        PointCheck check = check(new Raw(seoul, 1.0, 1.0, null, null), new Raw(NOW.atOffset(ZoneOffset.UTC).plusNanos(900_000), 1.0, 1.0, null, null));
        assertThat(check.rejected()).containsExactly(new Rejected(1, DUPLICATE_IN_BATCH));
    }

    @Test
    @DisplayName("여러 사유에 걸리면 OUT_OF_RANGE → FUTURE → TOO_OLD → DUPLICATE_IN_BATCH 순으로 하나만")
    void priority() {
        assertThat(reasons(new Raw(NOW.atOffset(ZoneOffset.UTC).plusHours(1), 91.0, 0.0, null, null),
                new Raw(NOW.atOffset(ZoneOffset.UTC).minusDays(2), 91.0, 0.0, null, null))).containsExactly(OUT_OF_RANGE, OUT_OF_RANGE);
        assertThat(check(at(Duration.ofHours(1)), at(Duration.ofHours(1))).rejected()).extracting(Rejected::reason).containsExactly(FUTURE, FUTURE);
    }

    @Test
    @DisplayName("recordedAt · lat · lng 가 빠진 점이나 null 점이 있으면 요청 전체 400")
    void requiredFields() {
        OffsetDateTime at = NOW.atOffset(ZoneOffset.UTC);
        for (Raw bad : Arrays.asList(new Raw(null, 1.0, 1.0, null, null), new Raw(at, null, 1.0, null, null), new Raw(at, 1.0, null, null, null), null)) {
            assertThatThrownBy(() -> PointCheck.of(1, Arrays.asList(point(0, 1, 1, null, null), bad), NOW))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    private static Raw point(int secondsAgo, double lat, double lng, Double speed, Double heading) {
        return new Raw(NOW.atOffset(ZoneOffset.UTC).minusSeconds(secondsAgo), lat, lng, speed, heading);
    }

    private static Raw at(Duration fromNow) {
        return new Raw(NOW.plus(fromNow).atOffset(ZoneOffset.UTC), 1.0, 1.0, null, null);
    }

    private static PointCheck check(Raw... points) {
        return PointCheck.of(1, List.of(points), NOW);
    }

    private static List<RejectReason> reasons(Raw... points) {
        return check(points).rejected().stream().map(Rejected::reason).toList();
    }
}

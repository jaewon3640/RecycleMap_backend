package com.example.RecycleProject.tracking.internal.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 한 요청의 점들을 하나씩 검사한다 (계약 §2-1, §3b-4~6). 한 점이 틀려도 나머지는 받는다. */
public record PointCheck(List<LocationPoint> accepted, List<Rejected> rejected) {

    static final Duration MAX_FUTURE = Duration.ofMinutes(1);
    static final Duration MAX_AGE = Duration.ofHours(24);

    /** 단말이 보낸 그대로의 점 */
    public record Raw(OffsetDateTime recordedAt, Double lat, Double lng, Double speedKmh, Double heading) {
    }

    public record Rejected(int index, RejectReason reason) {
    }

    /** 필수값이 빠진 점이 하나라도 있으면 요청 전체 400. */
    public static PointCheck of(long vehicleId, List<Raw> points, Instant now) {
        for (int i = 0; i < points.size(); i++) {
            Raw p = points.get(i);
            if (p == null || p.recordedAt() == null || p.lat() == null || p.lng() == null) {
                throw Tracks.invalid("points[" + i + "] 에 recordedAt · lat · lng 가 필요합니다.");
            }
        }
        List<LocationPoint> accepted = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        Set<Instant> seen = new HashSet<>(); // 받아들인 점의 시각만: 거절된 점과 시각이 같은 것은 중복이 아니다
        for (int i = 0; i < points.size(); i++) {
            Raw p = points.get(i);
            RejectReason reason = outOfRange(p) ? RejectReason.OUT_OF_RANGE : timeProblem(p.recordedAt().toInstant(), now);
            // DB 가 DATETIME(3) 이라 밀리초 아래만 다른 두 점은 저장할 때 같은 행이 된다 → 여기서 먼저 자르고 비교한다
            Instant recordedAt = (reason == null) ? p.recordedAt().toInstant().truncatedTo(ChronoUnit.MILLIS) : null;
            if (reason == null && !seen.add(recordedAt)) reason = RejectReason.DUPLICATE_IN_BATCH;
            if (reason != null) rejected.add(new Rejected(i, reason));
            else accepted.add(new LocationPoint(vehicleId, recordedAt, p.lat(), p.lng(), p.speedKmh(), p.heading(), now));
        }
        return new PointCheck(accepted, rejected);
    }

    private static boolean outOfRange(Raw p) {
        return !within(p.lat(), -90, 90) || !within(p.lng(), -180, 180)
                || (p.speedKmh() != null && !within(p.speedKmh(), 0, Double.MAX_VALUE))
                || (p.heading() != null && !within(p.heading(), 0, 360));
    }

    /** NaN · 무한대도 범위 밖이다 */
    private static boolean within(double value, double min, double max) {
        return value >= min && value <= max;
    }

    private static RejectReason timeProblem(Instant recordedAt, Instant now) {
        if (recordedAt.isAfter(now.plus(MAX_FUTURE))) return RejectReason.FUTURE;
        if (recordedAt.isBefore(now.minus(MAX_AGE))) return RejectReason.TOO_OLD;
        return null;
    }
}

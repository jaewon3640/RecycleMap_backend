package com.example.RecycleProject.tracking.internal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 위치추적 설정값 (계약 §1). 말이 안 되는 값이면 앱이 뜨지 않는다. */
@Component
public record TrackingSettings(@Value("${recycle.tracking.enabled:false}") boolean enabled,
                               @Value("${recycle.tracking.retention-days:7}") int retentionDays,
                               @Value("${recycle.tracking.stale-seconds:30}") int staleSeconds,
                               @Value("${recycle.tracking.max-batch:100}") int maxBatch) {

    public TrackingSettings {
        // 24시간 전 점까지 받고 Kafka 에도 하루 머물 수 있다. 그보다 짧게 지우면 요약한 뒤에 그날 점이 또 들어온다
        if (retentionDays < 3) throw new IllegalArgumentException("recycle.tracking.retention-days 는 3 이상이어야 합니다: " + retentionDays);
        if (staleSeconds < 1) throw new IllegalArgumentException("recycle.tracking.stale-seconds 는 1 이상이어야 합니다: " + staleSeconds);
        if (maxBatch < 1) throw new IllegalArgumentException("recycle.tracking.max-batch 는 1 이상이어야 합니다: " + maxBatch);
    }

    public Duration staleAfter() {
        return Duration.ofSeconds(staleSeconds);
    }
}

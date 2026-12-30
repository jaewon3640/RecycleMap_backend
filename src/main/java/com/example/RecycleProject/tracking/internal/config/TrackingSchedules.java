package com.example.RecycleProject.tracking.internal.config;

import com.example.RecycleProject.tracking.internal.service.LocationCleanupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 주기 실행 (outbox 릴레이의 1초 주기도 여기서 켜진다). 테스트는 schedules=false 로 두고 메서드를 직접 부른다. */
@Slf4j
@Configuration
@EnableScheduling
@ConditionalOnExpression("${recycle.tracking.enabled:false} and ${recycle.tracking.schedules:true}")
@RequiredArgsConstructor
class TrackingSchedules {

    private final KafkaAdmin kafkaAdmin;
    private final LocationCleanupService cleanupService;
    private volatile boolean topicsReady;

    /** 기동을 막지 않고 토픽을 만든다. 브로커가 앱보다 늦게 떠도 될 때까지 다시 한다. */
    @Scheduled(fixedDelay = 10_000)
    void createTopics() {
        if (topicsReady) return;
        topicsReady = kafkaAdmin.initialize();
        if (topicsReady) log.info("[Tracking] Kafka 토픽 준비 완료");
    }

    @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Seoul")
    void cleanUp() {
        cleanupService.run();
    }
}

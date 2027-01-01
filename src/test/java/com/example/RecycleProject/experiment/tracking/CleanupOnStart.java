package com.example.RecycleProject.experiment.tracking;

import com.example.RecycleProject.tracking.internal.service.LocationCleanupService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 실험용: 03:00 을 기다리지 않고 앱이 뜨자마자 정리 잡을 한 번 돌리고 걸린 시간을 남긴다. */
@Component
@ConditionalOnProperty(name = "experiment.run-cleanup", havingValue = "true")
public class CleanupOnStart implements ApplicationRunner {

    private final LocationCleanupService cleanup;
    private final MeterRegistry metrics;
    private volatile double seconds;

    CleanupOnStart(LocationCleanupService cleanup, MeterRegistry metrics) {
        this.cleanup = cleanup;
        this.metrics = metrics;
    }

    @Override
    public void run(ApplicationArguments args) {
        long start = System.nanoTime();
        cleanup.run();
        seconds = (System.nanoTime() - start) / 1e9;
        metrics.gauge("experiment.cleanup.seconds", this, c -> c.seconds); // 게이지는 약한 참조만 갖는다 → 지역 변수를 넘기면 GC 뒤에 NaN 이 된다
    }
}

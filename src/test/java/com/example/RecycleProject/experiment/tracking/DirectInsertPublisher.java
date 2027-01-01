package com.example.RecycleProject.experiment.tracking;

import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.service.LocationPublisher;
import com.example.RecycleProject.tracking.internal.service.LocationRecorder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/** 비교 실험용: Kafka 를 거치지 않고 요청 스레드에서 바로 DB · Redis 에 쓴다. 실험 앱에만 클래스 파일을 얹어 켠다 (TrackingExperimentTest). */
@Component
@Primary
@ConditionalOnProperty(name = "experiment.direct-insert", havingValue = "true")
public class DirectInsertPublisher implements LocationPublisher {

    private final LocationRecorder recorder;

    DirectInsertPublisher(LocationRecorder recorder) {
        this.recorder = recorder;
    }

    @Override
    public void publish(List<LocationPoint> points) {
        recorder.record(points);
    }
}

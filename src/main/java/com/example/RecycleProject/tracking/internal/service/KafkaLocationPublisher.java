package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.common.config.KafkaTopics;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * vehicle.location 으로 보내고, 브로커가 모두 받았다고 답할 때까지(acks=all) 기다린다.
 * 기다리지 않고 202 를 주면 브로커가 죽었을 때 단말은 성공으로 알고 점을 지워 버린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class KafkaLocationPublisher implements LocationPublisher {

    private static final long SEND_TIMEOUT_SECONDS = 10; // delivery.timeout.ms(3초)가 먼저 끝난다. 설정이 잘못됐을 때의 안전망

    private final KafkaTemplate<String, String> kafka;
    private final KafkaTopics topics;
    private final ObjectMapper objectMapper;

    @Override
    public void publish(List<LocationPoint> points) {
        try {
            List<CompletableFuture<?>> sending = new ArrayList<>(points.size());
            for (LocationPoint p : points) { // 브로커가 없으면 첫 send 가 max.block.ms 뒤에 실패하므로 나머지는 시도하지 않는다
                sending.add(kafka.send(topics.location(), String.valueOf(p.vehicleId()), json(p)));
            }
            CompletableFuture.allOf(sending.toArray(CompletableFuture[]::new)).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("[Tracking] Kafka 로 보내지 못했다: {}", e.toString());
            throw new ApiException(ErrorCode.TRACKING_UNAVAILABLE);
        }
    }

    private String json(LocationPoint point) throws JsonProcessingException {
        return objectMapper.writeValueAsString(point);
    }
}

package com.example.RecycleProject.tracking.internal.consumer;

import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.service.LocationRecorder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * vehicle.location 소비자. 한 번에 최대 500건을 DB · Redis 에 쓰고, 메서드가 정상으로 끝나야 오프셋이 커밋된다.
 * 커밋 전에 죽으면 같은 묶음을 다시 받지만, 저장이 멱등이라 결과는 같다.
 */
@Component
@ConditionalOnProperty(name = "recycle.tracking.enabled", havingValue = "true")
@RequiredArgsConstructor
public class LocationConsumer {

    private final LocationRecorder recorder;
    private final ObjectMapper objectMapper;

    @KafkaListener(id = "vehicle-location", topics = "#{@kafkaTopics.location()}", groupId = "#{@kafkaTopics.group('tracking-location')}",
            batch = "true", concurrency = "${recycle.tracking.consumer-concurrency:3}", properties = "max.poll.records=500")
    public void consume(List<ConsumerRecord<String, String>> records) {
        List<LocationPoint> points = new ArrayList<>(records.size());
        for (ConsumerRecord<String, String> record : records) {
            try {
                points.add(objectMapper.readValue(record.value(), LocationPoint.class));
            } catch (JsonProcessingException | IllegalArgumentException e) { // IllegalArgument: 값이 null
                recorder.record(points); // 앞의 정상 점들은 저장하고, 이 메시지 하나만 DLT 로 보낸 뒤 그 다음부터 이어 간다
                throw new BatchListenerFailedException("읽을 수 없는 위치 메시지",
                        new UnreadableMessageException("offset " + record.offset(), e), record);
            }
        }
        recorder.record(points);
    }
}

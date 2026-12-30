package com.example.RecycleProject.tracking.internal.consumer;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.outbox.OutboxMessage;
import com.example.RecycleProject.outbox.OutboxPort;
import com.example.RecycleProject.tracking.internal.repository.ManifestStatusStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** 관제 소비자: manifest.events → Redis manifest:status:{id}. 이미 본 outboxId 이하는 버린다 (중복 · 순서 역전). */
@Component
@ConditionalOnProperty(name = "recycle.tracking.enabled", havingValue = "true")
@RequiredArgsConstructor
public class ManifestEventConsumer {

    private final ManifestStatusStore statusStore;
    private final ObjectMapper objectMapper;

    @KafkaListener(id = "manifest-events", topics = "#{@kafkaTopics.manifestEvents()}", groupId = "#{@kafkaTopics.group('tracking-control')}")
    public void consume(ConsumerRecord<String, String> record) {
        OutboxMessage message;
        ManifestStatus status;
        try {
            message = objectMapper.readValue(record.value(), OutboxMessage.class);
            if (!OutboxPort.MANIFEST_STATUS_CHANGED.equals(message.eventType())) return; // 나중에 생길 다른 이벤트
            status = ManifestStatus.valueOf(message.payload().path("to").asText());
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new UnreadableMessageException("읽을 수 없는 인계서 이벤트: offset " + record.offset(), e);
        }
        statusStore.updateIfNewer(message.aggregateId(), status, message.outboxId());
    }
}

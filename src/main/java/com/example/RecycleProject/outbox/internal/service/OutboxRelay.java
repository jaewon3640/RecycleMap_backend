package com.example.RecycleProject.outbox.internal.service;

import com.example.RecycleProject.common.config.KafkaTopics;
import com.example.RecycleProject.outbox.OutboxMessage;
import com.example.RecycleProject.outbox.OutboxPort;
import com.example.RecycleProject.outbox.internal.repository.OutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * outbox → Kafka. 1초마다 최대 {@link #BATCH} 건 (계약 §3).
 * <ul>
 *   <li>발행 → published_at 기록 순서라, 그 사이에 죽으면 같은 이벤트를 다시 보낸다 (at-least-once). 소비자가 outboxId 로 무시한다.</li>
 *   <li>여러 인스턴스는 FOR UPDATE SKIP LOCKED 로 나눈다. 잠금이 트랜잭션에 묶여 있어 인스턴스가 죽으면 DB 가 바로 풀고, 잠금용 표나 의존성이 필요 없다.
 *       대신 두 인스턴스가 앞뒤 묶음을 나눠 가지면 발행 순서가 바뀔 수 있어, 소비자는 더 큰 outboxId 만 받아들인다.</li>
 *   <li>READ_COMMITTED: 기본값 REPEATABLE_READ 의 잠금 읽기는 인덱스 끝의 틈까지 잠가, 발행하는 동안 새 outbox 행의 INSERT(= 인계서 전이)가 멈춘다.</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "recycle.tracking.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OutboxRelay {

    static final int BATCH = 100;
    private static final long SEND_TIMEOUT_SECONDS = 10; // delivery.timeout.ms 보다 길게: 실패는 Kafka 클라이언트가 먼저 알려 준다

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final KafkaTopics topics;
    private final ObjectMapper objectMapper;

    /** 발행에 성공한 것만 표시한다. 실패한 행은 published_at 이 비어 있어 다음 차례에 다시 보낸다. 돌려주는 값 = 발행한 수. */
    @Scheduled(fixedRate = 1000)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int publishPending() {
        List<OutboxRepository.Row> rows = repository.lockUnpublished(BATCH);
        if (rows.isEmpty()) return 0;
        List<Long> published = new ArrayList<>();
        try {
            Map<Long, CompletableFuture<?>> sending = new LinkedHashMap<>();
            for (OutboxRepository.Row row : rows) { // 브로커가 없으면 첫 send 에서 예외 → 나머지는 시도하지 않는다
                sending.put(row.id(), kafka.send(topic(row), String.valueOf(row.aggregateId()), json(row)));
            }
            for (Map.Entry<Long, CompletableFuture<?>> e : sending.entrySet()) {
                e.getValue().get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                published.add(e.getKey());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("[Outbox] 발행 실패, 다음 차례에 다시 보낸다 ({} / {} 건 발행): {}", published.size(), rows.size(), e.toString());
        }
        repository.markPublished(published, LocalDateTime.now(OutboxWriter.ZONE));
        return published.size();
    }

    private String topic(OutboxRepository.Row row) {
        if (OutboxPort.MANIFEST.equals(row.aggregateType())) return topics.manifestEvents();
        throw new IllegalStateException("보낼 토픽을 모르는 aggregate_type: " + row.aggregateType());
    }

    private String json(OutboxRepository.Row row) throws JsonProcessingException {
        return objectMapper.writeValueAsString(new OutboxMessage(row.id(), row.aggregateType(), row.aggregateId(), row.eventType(),
                objectMapper.readTree(row.payload())));
    }
}

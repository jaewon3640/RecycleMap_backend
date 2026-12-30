package com.example.RecycleProject.outbox.internal.service;

import com.example.RecycleProject.outbox.OutboxPort;
import com.example.RecycleProject.outbox.internal.repository.OutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Service
class OutboxWriter implements OutboxPort {

    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    private final OutboxRepository repository;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    OutboxWriter(OutboxRepository repository, ObjectMapper objectMapper, @Value("${recycle.tracking.enabled:false}") boolean enabled) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    /** MANDATORY: 트랜잭션 밖에서 부르면 업무 변경과 따로 커밋되므로 막는다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String aggregateType, long aggregateId, String eventType, Object payload) {
        if (!enabled) return;
        try {
            repository.insert(aggregateType, aggregateId, eventType, objectMapper.writeValueAsString(payload), LocalDateTime.now(ZONE));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("outbox payload 를 JSON 으로 바꾸지 못했습니다: " + eventType, e);
        }
    }
}

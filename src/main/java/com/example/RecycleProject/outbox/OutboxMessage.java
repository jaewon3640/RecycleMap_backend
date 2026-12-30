package com.example.RecycleProject.outbox;

import com.fasterxml.jackson.databind.JsonNode;

/** Kafka 로 나가는 값. outboxId 는 한 번만 만들어지고 커지기만 하므로, 소비자가 중복과 뒤늦은 이벤트를 가려낼 수 있다. */
public record OutboxMessage(long outboxId, String aggregateType, long aggregateId, String eventType, JsonNode payload) {
}

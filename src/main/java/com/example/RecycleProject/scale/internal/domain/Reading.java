package com.example.RecycleProject.scale.internal.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 받은 계근 메시지 하나. valid = false 면 INVALID_PAYLOAD 이고, 읽을 수 있었던 값만 들어 있다 (나머지는 null).
 *
 * @param processorId 토픽의 처리 회사. 토픽을 읽을 수 없으면 0
 * @param topicScaleId 토픽의 계근기 번호. 본문의 scaleId 와 다르면 어느 계근기인지 알 수 없다 (UNKNOWN_SCALE)
 */
public record Reading(String messageId, long processorId, Long topicScaleId, Long scaleId, String plate,
                      BigDecimal grossKg, BigDecimal tareKg, LocalDateTime measuredAt,
                      LocalDateTime receivedAt, String raw, boolean valid) {

    /** 트럭 순중량. 무게가 하나라도 없으면 null. */
    public BigDecimal netKg() {
        return (grossKg == null || tareKg == null || !valid) ? null : grossKg.subtract(tareKg);
    }

    /** 값은 읽었지만 저장 · 처리할 수 없는 메시지를 INVALID_PAYLOAD 로 돌린다. */
    public Reading asInvalid() {
        return new Reading(messageId, processorId, topicScaleId, scaleId, plate, grossKg, tareKg, measuredAt, receivedAt, raw, false);
    }
}

package com.example.RecycleProject.scale.internal.domain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;

/**
 * MQTT 토픽 + 본문 → {@link Reading}. 어떤 바이트가 와도 예외를 던지지 않는다:
 * 예외가 나면 ACK 를 못 하고, 브로커가 같은 메시지를 끝없이 다시 보내 뒤의 정상 메시지까지 막기 때문이다.
 */
public final class ReadingParser {

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final int MAX_MESSAGE_ID = 64;
    private static final int MAX_PLATE = 20;

    private ReadingParser() {
    }

    public static Reading parse(String topic, byte[] payload, LocalDateTime receivedAt) {
        String[] parts = topic == null ? new String[0] : topic.split("/"); // scale/{processorId}/{scaleId}/reading
        Long processorId = parts.length == 4 ? positive(parts[1]) : null;
        Long topicScaleId = parts.length == 4 ? positive(parts[2]) : null;
        String raw = new String(payload, StandardCharsets.UTF_8);

        JsonNode body = read(raw);
        String messageId = text(body, "messageId", MAX_MESSAGE_ID);
        Long scaleId = scaleId(body);
        String plate = text(body, "plate", MAX_PLATE);
        BigDecimal gross = kg(body, "grossKg");
        BigDecimal tare = kg(body, "tareKg");
        LocalDateTime measuredAt = time(body);

        boolean valid = processorId != null && messageId != null && scaleId != null && plate != null && measuredAt != null
                && gross != null && tare != null && gross.signum() >= 0 && tare.signum() >= 0 && tare.compareTo(gross) <= 0;
        return new Reading(messageId != null ? messageId : fallbackId(payload),
                processorId == null ? 0 : processorId, topicScaleId, scaleId != null ? scaleId : topicScaleId,
                plate, gross, tare, measuredAt, receivedAt, raw, valid);
    }

    /** 메시지 번호를 읽을 수 없을 때: 같은 원문이면 같은 번호 → 다시 와도 중복으로 걸린다 (§5b-5). */
    static String fallbackId(byte[] payload) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(payload);
            return "invalid-" + HexFormat.of().formatHex(hash).substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // 모든 JDK 에 있다
        }
    }

    private static JsonNode read(String raw) {
        try {
            JsonNode node = JSON.readTree(raw);
            return node != null && node.isObject() ? node : JSON.createObjectNode();
        } catch (JsonProcessingException e) {
            return JSON.createObjectNode();
        }
    }

    private static String text(JsonNode body, String field, int max) {
        JsonNode node = body.get(field);
        if (node == null || !node.isTextual()) return null;
        String value = node.textValue().strip();
        return value.isEmpty() || value.codePointCount(0, value.length()) > max ? null : value;
    }

    private static Long scaleId(JsonNode body) {
        JsonNode node = body.get("scaleId");
        return node != null && node.isIntegralNumber() && node.canConvertToLong() && node.longValue() > 0 ? node.longValue() : null;
    }

    private static BigDecimal kg(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || !node.isNumber() || !Readings.isStorableKg(node.decimalValue())) return null;
        return node.decimalValue().setScale(1);
    }

    /** offset 이 있는 시각만. DB 에 못 넣는 연도는 읽지 못한 값으로 본다. */
    private static LocalDateTime time(JsonNode body) {
        JsonNode node = body.get("measuredAt");
        if (node == null || !node.isTextual()) return null;
        try {
            LocalDateTime at = OffsetDateTime.parse(node.textValue()).atZoneSameInstant(Readings.ZONE).toLocalDateTime();
            return at.getYear() < 2000 || at.getYear() > 2100 ? null : at.truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static Long positive(String value) {
        try {
            long id = Long.parseLong(value);
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

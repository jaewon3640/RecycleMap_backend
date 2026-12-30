package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.common.config.KafkaTopics;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaLocationPublisherTest {

    @Test
    @DisplayName("브로커가 없으면 점이 100개여도 한 번만 기다리고 503 TRACKING_UNAVAILABLE")
    void brokerDown() {
        DefaultKafkaProducerFactory<String, String> factory = new DefaultKafkaProducerFactory<>(
                Map.of("bootstrap.servers", "localhost:1", "max.block.ms", 300), new StringSerializer(), new StringSerializer());
        try {
            var publisher = new KafkaLocationPublisher(new KafkaTemplate<>(factory), new KafkaTopics(""),
                    JsonMapper.builder().addModule(new JavaTimeModule()).build());
            LocationPoint point = new LocationPoint(1, Instant.now(), 37.5, 127.0, null, null, Instant.now());
            long start = System.nanoTime();
            assertThatThrownBy(() -> publisher.publish(Collections.nCopies(100, point)))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TRACKING_UNAVAILABLE));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5)); // 점마다 기다리면 30초
        } finally {
            factory.destroy();
        }
    }
}

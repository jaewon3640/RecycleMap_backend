package com.example.RecycleProject.tracking.internal.config;

import com.example.RecycleProject.common.config.KafkaTopics;
import com.example.RecycleProject.tracking.internal.consumer.DeadLetterRecorder;
import com.example.RecycleProject.tracking.internal.consumer.UnreadableMessageException;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.util.backoff.FixedBackOff;

import java.util.List;

/**
 * 토픽과 소비 실패 처리 (계약 §3). 위치추적이 꺼져 있으면 이 설정도, 소비자도 만들어지지 않아 브로커에 연결하지 않는다.
 */
@Configuration
@ConditionalOnProperty(name = "recycle.tracking.enabled", havingValue = "true")
class TrackingKafkaConfig {

    /** key = vehicleId → 같은 차량은 항상 같은 파티션이라 차량 안에서 순서가 지켜진다 */
    @Bean
    NewTopic locationTopic(KafkaTopics topics) {
        return TopicBuilder.name(topics.location()).partitions(6).replicas(1).build();
    }

    @Bean
    NewTopic locationDeadLetterTopic(KafkaTopics topics) {
        return TopicBuilder.name(topics.location() + KafkaTopics.DLT_SUFFIX).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic manifestEventsTopic(KafkaTopics topics) {
        return TopicBuilder.name(topics.manifestEvents()).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic manifestEventsDeadLetterTopic(KafkaTopics topics) {
        return TopicBuilder.name(topics.manifestEvents() + KafkaTopics.DLT_SUFFIX).partitions(1).replicas(1).build();
    }

    /**
     * 기본값(LoggingProducerListener)은 보내지 못한 메시지마다 본문과 함께 ERROR 를 남긴다: 브로커 30초 중단에 1만 건이 넘었고 차량 좌표까지 로그에 남았다.
     * 실패는 보낸 쪽(수집 · 릴레이 · DLT)이 한 번씩 남기므로 여기서는 아무것도 하지 않는다.
     */
    @Bean
    ProducerListener<Object, Object> quietProducerListener() {
        return new ProducerListener<>() {
        };
    }

    /** 1초 간격으로 3번 다시 하고, 그래도 안 되면 {토픽}.DLT 로 보낸다. 읽을 수 없는 메시지는 다시 해도 같으므로 바로 보낸다. */
    @Bean
    DefaultErrorHandler trackingErrorHandler(KafkaTemplate<String, String> kafka, KafkaTopics topics, MeterRegistry metrics) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, e) -> new TopicPartition(record.topic() + KafkaTopics.DLT_SUFFIX, 0));
        DefaultErrorHandler handler = new DefaultErrorHandler(
                new DeadLetterRecorder(recoverer, metrics, List.of(topics.location(), topics.manifestEvents())), new FixedBackOff(1000, 3));
        handler.addNotRetryableExceptions(UnreadableMessageException.class);
        return handler;
    }
}

package com.example.RecycleProject.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Kafka 토픽 · 소비자 그룹 이름 (docs/w7-api-contract.md §3). prefix 는 실험 · 테스트가 개발용 토픽과 섞이지 않게 할 때만 준다. */
@Component
public record KafkaTopics(@Value("${recycle.tracking.topic-prefix:}") String prefix) {

    public static final String DLT_SUFFIX = ".DLT";

    public String location() {
        return prefix + "vehicle.location";
    }

    public String manifestEvents() {
        return prefix + "manifest.events";
    }

    public String group(String name) {
        return prefix + name;
    }
}

package com.example.RecycleProject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 운영 프로파일은 Kafka 없이 뜬다 (docs/w7-api-contract.md §0): application-prod.yaml 그대로, 브로커 주소는 닫힌 포트.
 * prod 는 데모 스크립트를 읽지 않아 테스트 스키마의 Flyway 이력과 맞지 않으므로 전용 스키마({테스트 스키마}_prod)를 쓴다.
 */
@SpringBootTest(properties = {"spring.kafka.bootstrap-servers=localhost:1", "spring.kafka.listener.auto-startup=true", "recycle.tracking.schedules=true"})
@ActiveProfiles("prod")
class ProdProfileStartupTest {

    @DynamicPropertySource
    static void ownSchema(DynamicPropertyRegistry registry) {
        String url = System.getenv().getOrDefault("SPRING_DATASOURCE_URL",
                "jdbc:mysql://localhost:3306/recycle_test?serverTimezone=Asia/Seoul&characterEncoding=UTF-8&rewriteBatchedStatements=true");
        registry.add("spring.datasource.url", () -> url.replaceFirst("(/[A-Za-z0-9_]+)\\?", "$1_prod?createDatabaseIfNotExist=true&"));
    }

    @Autowired Environment environment;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @Autowired JdbcTemplate jdbc;
    @Value("${recycle.tracking.enabled}") boolean enabled;

    @Test
    @DisplayName("prod 프로파일: 위치추적이 꺼진 채로 뜨고, 소비자가 없고, V8 까지 적용된다")
    void startsWithoutKafka() {
        assertThat(environment.getActiveProfiles()).containsExactly("prod");
        assertThat(enabled).isFalse();
        assertThat(listeners.getListenerContainers()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '8' AND success = 1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM company", Integer.class)).as("데모 데이터 없음").isZero();
    }
}

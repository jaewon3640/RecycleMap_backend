package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 브로커(localhost:9092, docker compose up -d kafka)로 토픽 생성부터 끝까지. ./gradlew kafkaTest */
@Tag("kafka")
@SpringBootTest(properties = {"recycle.tracking.enabled=true", "recycle.tracking.schedules=true", "spring.kafka.listener.auto-startup=true",
        "spring.kafka.consumer.auto-offset-reset=earliest", "spring.kafka.consumer.properties.metadata.max.age.ms=1000",
        "spring.kafka.producer.acks=all"})
@AutoConfigureMockMvc
@DirtiesContext
class KafkaPipelineTest {

    private static final String PREFIX = "test-" + System.nanoTime() + ".";

    @DynamicPropertySource
    static void ownTopics(DynamicPropertyRegistry registry) {
        registry.add("recycle.tracking.topic-prefix", () -> PREFIX);
    }

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired JwtTokenProvider jwt;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired MeterRegistry metrics;
    private ScaleFixture f;
    private long adminId;

    @BeforeEach
    void setUp() {
        f = new ScaleFixture(jdbc);
        adminId = jdbc.queryForObject("SELECT user_id FROM `user` WHERE email = 'admin@recycle.com'", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM vehicle_location WHERE vehicle_id = ?", f.vehicle);
        jdbc.update("DELETE FROM outbox");
        redis.delete("vehicle:pos:" + f.vehicle);
        f.cleanUp();
    }

    @AfterAll
    static void deleteTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", "localhost:9092"))) {
            admin.deleteTopics(admin.listTopics().names().get().stream().filter(t -> t.startsWith(PREFIX)).toList()).all().get();
        }
    }

    @Test
    @DisplayName("batch 202 → Kafka → DB 100행 + Redis 최신 위치 → positions 에 보인다")
    void locations() throws Exception {
        String token = jwt.createAccessToken(adminId, Role.TRANSPORTER_STAFF, f.transporter);
        Instant now = Instant.now();
        String points = IntStream.range(0, 100).mapToObj(i -> "{\"recordedAt\":\"" + now.minusSeconds(i) + "\",\"lat\":" + (37.5 + i * 0.001) + ",\"lng\":127.0}")
                .collect(Collectors.joining(","));
        String body = "{\"vehicleId\":" + f.vehicle + ",\"points\":[" + points + "]}";
        await(() -> batch(token, body) == 202); // 토픽이 만들어질 때까지는 503
        batch(token, body);                     // 같은 묶음을 또 보내도

        await(() -> f.count("vehicle_location", "vehicle_id = ?", f.vehicle) == 100 && Boolean.TRUE.equals(redis.hasKey("vehicle:pos:" + f.vehicle)));
        mockMvc.perform(get("/api/tracking/positions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].lat").value(37.5)).andExpect(jsonPath("$[0].stale").value(false));
    }

    @Test
    @DisplayName("깨진 메시지는 vehicle.location.DLT 로 가고, 그 뒤의 정상 메시지는 계속 처리된다")
    void deadLetter() throws Exception {
        String key = String.valueOf(f.vehicle);
        String good = "{\"vehicleId\":" + f.vehicle + ",\"recordedAt\":\"" + Instant.now() + "\",\"lat\":37.5,\"lng\":127.0,\"receivedAt\":\"" + Instant.now() + "\"}";
        await(() -> send(PREFIX + "vehicle.location", key, "{깨짐"));
        send(PREFIX + "vehicle.location", key, good);
        await(() -> f.count("vehicle_location", "vehicle_id = ?", f.vehicle) == 1);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", "localhost:9092"), new StringDeserializer(), new StringDeserializer())) {
            TopicPartition dlt = new TopicPartition(PREFIX + "vehicle.location.DLT", 0);
            consumer.assign(List.of(dlt));
            consumer.seekToBeginning(List.of(dlt));
            assertThat(consumer.poll(Duration.ofSeconds(10))).extracting(r -> r.value()).contains("{깨짐");
        }
        assertThat(metrics.get("tracking.dlt.count").tag("topic", PREFIX + "vehicle.location").counter().count()).isEqualTo(1);
        assertThat(metrics.get("tracking.dlt.count").tag("topic", PREFIX + "manifest.events").counter().count()).isZero();
    }

    @Test
    @DisplayName("인계서 전이 → outbox → manifest.events → Redis manifest:status")
    void manifestEvents() throws Exception {
        long manifest = f.manifest("ASSIGNED", 100);
        mockMvc.perform(post("/api/manifests/" + manifest + "/transitions").contentType(MediaType.APPLICATION_JSON).content("{\"to\":\"CANCELLED\",\"version\":2}")
                .header("Authorization", "Bearer " + jwt.createAccessToken(adminId, Role.ADMIN, null))).andExpect(status().isOk());
        await(() -> "CANCELLED".equals(redis.opsForHash().get("manifest:status:" + manifest, "status")));
        assertThat(f.count("outbox", "aggregate_id = ? AND published_at IS NOT NULL", manifest)).isEqualTo(1);
        redis.delete("manifest:status:" + manifest);
    }

    private int batch(String token, String body) {
        try {
            return mockMvc.perform(post("/api/tracking/batch").contentType(MediaType.APPLICATION_JSON).content(body)
                    .header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean send(String topic, String key, String value) {
        try {
            kafka.send(topic, key, value).get();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("40초 안에 끝나야 한다").isLessThan(deadline);
            Thread.sleep(200);
        }
    }
}

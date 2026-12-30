package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 위치추적을 켠 테스트. Kafka 로 보내는 쪽만 대역이고 MySQL · Redis 는 실제다. 소비자는 메서드를 직접 부른다. */
@TestPropertySource(properties = "recycle.tracking.enabled=true")
@Import(TrackingTestBase.MockKafka.class)
abstract class TrackingTestBase extends BaseTest {

    /** @MockitoBean 은 Boot 의 kafkaTemplate(@ConditionalOnMissingBean)과 등록 순서가 부딪혀 컨텍스트가 뜨지 않는다. 직접 등록하면 Boot 쪽이 물러난다. */
    @TestConfiguration
    static class MockKafka {

        @Bean
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafkaTemplate() {
            return mock(KafkaTemplate.class);
        }
    }

    @Autowired protected KafkaTemplate<String, String> kafka;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected StringRedisTemplate redis;
    @Autowired private JwtTokenProvider jwt;
    protected ScaleFixture f;
    protected long adminId;
    protected String admin, transporter, otherTransporter, emitter, processor;
    private final List<String> redisKeys = new ArrayList<>();

    @BeforeEach
    void trackingSetUp() {
        f = new ScaleFixture(jdbc);
        adminId = jdbc.queryForObject("SELECT user_id FROM `user` WHERE email = 'admin@recycle.com'", Long.class);
        admin = jwt.createAccessToken(adminId, Role.ADMIN, null);
        transporter = jwt.createAccessToken(adminId, Role.TRANSPORTER_STAFF, f.transporter);
        otherTransporter = jwt.createAccessToken(adminId, Role.TRANSPORTER_STAFF, f.emitter); // 다른 회사
        emitter = jwt.createAccessToken(adminId, Role.EMITTER_STAFF, f.emitter);
        processor = jwt.createAccessToken(adminId, Role.PROCESSOR_STAFF, f.processor);
        cleanKey("vehicle:pos:" + f.vehicle);
    }

    @AfterEach
    void trackingTearDown() {
        reset(kafka);
        redis.delete(redisKeys); // DB 는 롤백되지만 Redis 는 직접 지운다. AUTO_INCREMENT id 라 남기면 다음 실행의 다른 행과 겹칠 수 있다
    }

    protected void cleanKey(String key) {
        redis.delete(key);
        redisKeys.add(key);
    }

    protected ResultActions call(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8));
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    protected static ResultActions code(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }
}

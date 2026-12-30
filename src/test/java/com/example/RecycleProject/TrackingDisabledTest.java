package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.outbox.OutboxPort;
import com.example.RecycleProject.outbox.internal.service.OutboxRelay;
import com.example.RecycleProject.tracking.internal.consumer.LocationConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** recycle.tracking.enabled=false (테스트 · 운영 기본값): API 는 503, Kafka 쪽 빈은 만들어지지 않는다 (docs/w7-api-contract.md §2-6, §3b-2, §3b-8) */
class TrackingDisabledTest extends BaseTest {

    @Autowired JwtTokenProvider jwt;
    @Autowired ApplicationContext context;
    @Autowired OutboxPort outbox;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("tracking API 전부 503 TRACKING_DISABLED: 401 다음, 404 · 403 · 400(깨진 JSON 포함)보다 먼저")
    void everythingIsDisabled() throws Exception {
        List<MockHttpServletRequestBuilder> requests = List.of(
                post("/api/tracking/batch").contentType(MediaType.APPLICATION_JSON).content("{깨짐"),
                get("/api/tracking/positions"), get("/api/tracking/control?date=x"), get("/api/tracking/vehicles/999999999/track"));
        for (MockHttpServletRequestBuilder request : requests) {
            mockMvc.perform(request.header("Authorization", "Bearer " + jwt.createAccessToken(1L, Role.EMITTER_STAFF, 1L)))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("TRACKING_DISABLED"));
        }
        mockMvc.perform(get("/api/tracking/positions")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("소비자 · 릴레이가 없고, outbox 에도 쌓지 않는다")
    void noKafka() {
        assertThat(context.getBeanNamesForType(LocationConsumer.class)).isEmpty();
        assertThat(context.getBeanNamesForType(OutboxRelay.class)).isEmpty();
        assertThat(context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainers()).isEmpty();
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class);
        outbox.append("MANIFEST", 1, "MANIFEST_STATUS_CHANGED", Map.of("to", "ASSIGNED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class)).isEqualTo(before);
    }
}

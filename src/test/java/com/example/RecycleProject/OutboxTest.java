package com.example.RecycleProject;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.outbox.OutboxPort;
import com.example.RecycleProject.outbox.internal.repository.OutboxRepository;
import com.example.RecycleProject.outbox.internal.service.OutboxRelay;
import com.example.RecycleProject.tracking.internal.consumer.ManifestEventConsumer;
import com.example.RecycleProject.tracking.internal.repository.ManifestStatusStore;
import com.jayway.jsonpath.JsonPath;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** outbox → 릴레이 → 관제 소비자 (docs/w7-api-contract.md §3, §3b). 트랜잭션 사이의 동작을 보므로 실제로 커밋하고 직접 지운다. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OutboxTest extends TrackingTestBase {

    @Autowired OutboxPort outbox;
    @Autowired OutboxRelay relay;
    @Autowired OutboxRepository repository;
    @Autowired ManifestEventConsumer consumer;
    @Autowired ManifestStatusStore statuses;
    @Autowired PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM outbox"); // 테스트 스키마의 이 표는 이 클래스만 커밋한다
        f.cleanUp();
    }

    @Test
    @DisplayName("전이하면 이력과 함께 outbox 에 한 행, 거절된 전이(409)는 남기지 않는다")
    void recordedWithTheTransition() throws Exception {
        long manifest = f.manifest("ASSIGNED", 100);
        call(post("/api/manifests/" + manifest + "/transitions"), admin, "{\"to\":\"CANCELLED\",\"version\":2}").andExpect(status().isOk());
        call(post("/api/manifests/" + manifest + "/transitions"), admin, "{\"to\":\"CANCELLED\",\"version\":3}").andExpect(status().isConflict());

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox");
        assertThat(row).containsEntry("aggregate_type", "MANIFEST").containsEntry("aggregate_id", manifest)
                .containsEntry("event_type", "MANIFEST_STATUS_CHANGED").containsEntry("published_at", null);
        String payload = (String) row.get("payload");
        assertThat(JsonPath.<Integer>read(payload, "$.manifestId")).isEqualTo((int) manifest);
        assertThat(JsonPath.<String>read(payload, "$.from")).isEqualTo("ASSIGNED");
        assertThat(JsonPath.<String>read(payload, "$.to")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(payload, "$.at")).endsWith("+09:00");
    }

    @Test
    @DisplayName("업무 트랜잭션이 롤백되면 outbox 행도 없고, 트랜잭션 밖에서는 쓸 수 없다")
    void rollsBackTogether() {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            outbox.append("MANIFEST", 1, "MANIFEST_STATUS_CHANGED", Map.of("to", "ASSIGNED"));
            tx.setRollbackOnly();
        });
        assertThat(f.count("outbox", "1 = 1")).isZero();
        assertThatThrownBy(() -> outbox.append("MANIFEST", 1, "X", Map.of())).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    @DisplayName("릴레이: id 순으로 최대 100건, 발행에 성공한 것만 published_at 을 적고 실패한 것은 다음에 다시 보낸다")
    void relay() {
        append(120);
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        assertThat(relay.publishPending()).isEqualTo(100);
        assertThat(f.count("outbox", "published_at IS NULL")).isEqualTo(20);

        reset(kafka);
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("브로커 없음")));
        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(f.count("outbox", "published_at IS NULL")).isEqualTo(19);

        reset(kafka);
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        assertThat(relay.publishPending()).isEqualTo(19);
        assertThat(relay.publishPending()).isZero();
    }

    @Test
    @DisplayName("발행하는 동안 새 전이의 INSERT 가 막히지 않고, 다른 인스턴스는 잠긴 행을 건너뛴다")
    void doesNotBlockWriters() {
        append(50); // 한 묶음(100)보다 적어야 잠금 읽기가 인덱스 끝까지 간다 = 평소 상황
        CompletableFuture<Object> broker = new CompletableFuture<>(); // 브로커가 답하지 않는 동안 릴레이가 행을 잠그고 있다
        doReturn(broker).when(kafka).send(anyString(), anyString(), anyString());
        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(relay::publishPending);
        verify(kafka, timeout(5_000).times(50)).send(anyString(), anyString(), anyString());

        CompletableFuture<Void> insert = CompletableFuture.runAsync(() -> append(1));
        assertThat(insert).succeedsWithin(3, TimeUnit.SECONDS);
        TransactionTemplate other = new TransactionTemplate(transactionManager);
        other.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        List<OutboxRepository.Row> visible = other.execute(tx -> repository.lockUnpublished(100));
        assertThat(visible).hasSize(1);

        broker.complete(null);
        assertThat(first).succeedsWithin(5, TimeUnit.SECONDS).isEqualTo(50);
    }

    @Test
    @DisplayName("발행한 행을 지우는 동안에도 새 전이의 INSERT 가 막히지 않는다")
    void cleanupDoesNotBlockWriters() throws Exception {
        append(3);
        jdbc.update("UPDATE outbox SET published_at = '2020-01-01' WHERE aggregate_id < 2");
        // 실제 메서드에 붙은 트랜잭션 설정을 그대로 읽어, 지운 뒤 커밋하지 않은 채로 확인한다
        var attribute = new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()
                .getTransactionAttribute(OutboxPort.class.getMethod("deletePublishedBefore", LocalDateTime.class, int.class), AopUtils.getTargetClass(outbox));
        new TransactionTemplate(transactionManager, attribute).executeWithoutResult(tx -> {
            assertThat(repository.deletePublishedBefore(LocalDateTime.of(2021, 1, 1, 0, 0), 10)).isEqualTo(2);
            assertThat(CompletableFuture.runAsync(() -> append(1))).succeedsWithin(3, TimeUnit.SECONDS);
        });
        assertThat(f.count("outbox", "1 = 1")).isEqualTo(2);
    }

    @Test
    @DisplayName("관제 소비자: 같은 이벤트를 또 받거나 옛 이벤트가 늦게 와도 최신 상태가 남고, TTL 은 7일")
    void consumerIgnoresOldEvents() {
        cleanKey("manifest:status:77");
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            outbox.append("MANIFEST", 77, "MANIFEST_STATUS_CHANGED", Map.of("to", "ASSIGNED"));
            outbox.append("MANIFEST", 77, "MANIFEST_STATUS_CHANGED", Map.of("to", "IN_TRANSIT"));
        });
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        relay.publishPending();
        ArgumentCaptor<String> values = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(2)).send(eq("manifest.events"), eq("77"), values.capture());
        String assigned = values.getAllValues().get(0), inTransit = values.getAllValues().get(1);

        consumer.consume(record(assigned));
        assertThat(statuses.find(List.of(77L))).containsEntry(77L, ManifestStatus.ASSIGNED);
        for (String value : List.of(inTransit, inTransit, assigned)) consumer.consume(record(value));
        assertThat(statuses.find(List.of(77L))).containsEntry(77L, ManifestStatus.IN_TRANSIT);
        assertThat(redis.getExpire("manifest:status:77", TimeUnit.HOURS)).isBetween(24L * 7 - 1, 24L * 7);
    }

    private void append(int count) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            for (int i = 0; i < count; i++) outbox.append("MANIFEST", i, "MANIFEST_STATUS_CHANGED", Map.of("to", "ASSIGNED"));
        });
    }

    private static ConsumerRecord<String, String> record(String value) {
        return new ConsumerRecord<>("manifest.events", 0, 0, "77", value);
    }
}

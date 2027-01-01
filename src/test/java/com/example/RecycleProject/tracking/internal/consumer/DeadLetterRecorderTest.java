package com.example.RecycleProject.tracking.internal.consumer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.listener.ConsumerAwareRecordRecoverer;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DLT 로 보낸 건수: WARN 로그와 tracking.dlt.count (docs/w7-api-contract.md §3d-2) */
@ExtendWith(OutputCaptureExtension.class)
class DeadLetterRecorderTest {

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final List<Object> sent = new ArrayList<>();

    @Test
    @DisplayName("보낸 만큼 토픽별로 세고 WARN 한 줄씩. 아직 없는 토픽도 0 으로 보이고, 로그에 본문은 없다")
    void counts(CapturedOutput output) {
        DeadLetterRecorder recorder = recorder((record, consumer, e) -> sent.add(record.value()));
        assertThat(count("vehicle.location")).isZero();
        for (int offset = 7; offset < 9; offset++) {
            recorder.accept(record(offset), null, new RuntimeException("감싼 예외", new java.sql.SQLTransientConnectionException("DB 없음")));
        }
        assertThat(sent).hasSize(2);
        assertThat(count("vehicle.location")).isEqualTo(2);
        assertThat(count("manifest.events")).isZero();
        assertThat(output.getOut().lines().filter(l -> l.contains("DLT 로 보냄"))).hasSize(2).allMatch(l -> l.contains("WARN"))
                .last().asString().contains("vehicle.location-3@8", "SQLTransientConnectionException", "2건").doesNotContain("37.5");
    }

    @Test
    @DisplayName("DLT 로 보내지 못하면 예외를 그대로 내보내고 세지 않는다 (그 메시지는 다시 온다)")
    void failureIsNotCounted() {
        DeadLetterRecorder recorder = recorder((record, consumer, e) -> {
            throw new IllegalStateException("브로커 없음");
        });
        assertThatThrownBy(() -> recorder.accept(record(1), null, new RuntimeException())).hasMessage("브로커 없음");
        assertThat(count("vehicle.location")).isZero();
    }

    private DeadLetterRecorder recorder(ConsumerAwareRecordRecoverer publisher) {
        return new DeadLetterRecorder(publisher, metrics, List.of("vehicle.location", "manifest.events"));
    }

    private double count(String topic) {
        return metrics.get("tracking.dlt.count").tag("topic", topic).counter().count();
    }

    private static ConsumerRecord<String, String> record(long offset) {
        return new ConsumerRecord<>("vehicle.location", 3, offset, "1", "{\"lat\":37.5}");
    }
}

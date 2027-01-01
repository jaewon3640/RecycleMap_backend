package com.example.RecycleProject.tracking.internal.consumer;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.listener.ConsumerAwareRecordRecoverer;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 처리하지 못한 메시지를 DLT 로 보내고 건수를 남긴다: WARN 로그 + 메트릭 tracking.dlt.count{topic=원래 토픽} (계약 §3d-2).
 * 다시 처리하는 도구는 없다. 전체 오류와 원래 위치는 DLT 메시지의 헤더에 있으므로, 로그에는 본문(차량 좌표)과 스택을 남기지 않는다.
 */
@Slf4j
public class DeadLetterRecorder implements ConsumerAwareRecordRecoverer {

    public static final String METRIC = "tracking.dlt.count";

    private final ConsumerAwareRecordRecoverer publisher;
    private final Map<String, Counter> counters;

    /** topics 의 카운터를 미리 만든다: 한 건도 없을 때도 0 으로 보여야 "없음"과 "재지 않음"을 구별할 수 있다. */
    public DeadLetterRecorder(ConsumerAwareRecordRecoverer publisher, MeterRegistry metrics, List<String> topics) {
        this.publisher = publisher;
        this.counters = topics.stream().collect(Collectors.toUnmodifiableMap(Function.identity(),
                t -> Counter.builder(METRIC).description("처리하지 못해 DLT 로 보낸 메시지 수").tag("topic", t).register(metrics)));
    }

    /** DLT 로 보내는 데 실패하면 예외가 나가 세지 않는다. 그 메시지는 커밋되지 않고 다시 온다. */
    @Override
    public void accept(ConsumerRecord<?, ?> record, Consumer<?, ?> consumer, Exception e) {
        publisher.accept(record, consumer, e);
        Counter counter = counters.get(record.topic());
        counter.increment();
        log.warn("[Tracking] DLT 로 보냄: {}-{}@{}, 원인 {}, 기동 뒤 이 토픽 {}건", record.topic(), record.partition(), record.offset(),
                NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName(), (long) counter.count());
    }
}

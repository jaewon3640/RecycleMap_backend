package com.example.RecycleProject.scale.internal.service;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.scale.internal.domain.Reading;
import com.example.RecycleProject.scale.internal.domain.ReadingParser;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import com.example.RecycleProject.scale.internal.domain.Readings;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.NonTransientDataAccessResourceException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * MQTT 구독자가 메시지마다 부른다. 정상으로 끝나면 커밋된 것이고 그때 ACK 가 나간다. 예외를 던지면 ACK 가 나가지 않아 다시 받는다.
 * <ul>
 *   <li>동시 변경(수기 계근 · 같은 트럭의 다른 메시지)과 교착: 새 트랜잭션으로 다시 한다. 다시 보면 대개 늦은 계근이 된다.</li>
 *   <li>DB 연결 실패처럼 기다리면 풀리는 오류: 던진다.</li>
 *   <li>그 밖의 오류: 다시 받아도 똑같이 실패하면서 뒤의 메시지까지 막으므로, 원문을 INVALID_PAYLOAD 보류로 남기고 넘어간다.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReadingReceiver {

    private static final int MAX_ATTEMPTS = 5;

    private final ReadingProcessor processor;
    private final MeterRegistry meters;

    public ReadingResult receive(String topic, byte[] payload) {
        Timer.Sample sample = Timer.start(meters);
        Reading reading = ReadingParser.parse(topic, payload, Readings.now());
        ReadingResult result = processWithRetry(reading);
        sample.stop(Timer.builder("mqtt.reading.process").description("계근 메시지 수신 → 커밋")
                .tag("result", result.name()).publishPercentileHistogram().register(meters));
        return result;
    }

    private ReadingResult processWithRetry(Reading reading) {
        for (int attempt = 1; ; attempt++) {
            try {
                return processor.process(reading);
            } catch (ApiException | ConcurrencyFailureException e) { // 409 CONCURRENT_MODIFICATION · ALREADY_WEIGHED, 교착 · 잠금 시간 초과
                if (attempt == MAX_ATTEMPTS) throw e;
                log.info("[MQTT] 동시 변경으로 다시 처리 ({}회째) messageId={} : {}", attempt, reading.messageId(), e.getMessage());
                pause(20L * attempt);
            } catch (RuntimeException e) {
                if (isTemporary(e)) throw e;
                log.error("[MQTT] 처리할 수 없는 메시지를 보류로 남긴다 messageId={}", reading.messageId(), e);
                return processor.process(reading.asInvalid());
            }
        }
    }

    private static boolean isTemporary(RuntimeException e) {
        return e instanceof TransientDataAccessException || e instanceof RecoverableDataAccessException
                || e instanceof NonTransientDataAccessResourceException || e instanceof TransactionException;
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("계근 처리 중 중단됨", e);
        }
    }
}

package com.example.RecycleProject.scale.internal.service;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.scale.internal.domain.Reading;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 실패 종류별 처리: 예외를 던지면 ACK 가 나가지 않는다 (= 브로커가 다시 보낸다). */
class ReadingReceiverTest {

    private static final byte[] OK = """
            {"messageId":"m-1","scaleId":7,"plate":"P","grossKg":2,"tareKg":1,"measuredAt":"2027-05-03T10:35:00+09:00"}""".getBytes(StandardCharsets.UTF_8);

    private final ReadingProcessor processor = mock(ReadingProcessor.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReadingReceiver receiver = new ReadingReceiver(processor, meters);

    @Test
    @DisplayName("동시 변경 · 교착은 새 트랜잭션으로 다시 처리한다")
    void retriesConflicts() {
        when(processor.process(any())).thenThrow(new ApiException(ErrorCode.CONCURRENT_MODIFICATION))
                .thenThrow(new CannotAcquireLockException("deadlock")).thenReturn(ReadingResult.LATE_IGNORED);
        assertThat(receive()).isEqualTo(ReadingResult.LATE_IGNORED);
        assertThat(meters.get("mqtt.reading.process").tag("result", "LATE_IGNORED").timer().count()).isEqualTo(1);
    }

    @Test
    @DisplayName("5번 해도 충돌이면 던진다")
    void givesUp() {
        when(processor.process(any())).thenThrow(new CannotAcquireLockException("deadlock"));
        assertThatThrownBy(this::receive).isInstanceOf(CannotAcquireLockException.class);
        verify(processor, times(5)).process(any());
    }

    @Test
    @DisplayName("DB 에 연결할 수 없으면 바로 던진다 (ACK 하지 않고 다시 받는다)")
    void databaseDown() {
        when(processor.process(any())).thenThrow(new CannotCreateTransactionException("db down"));
        assertThatThrownBy(this::receive).isInstanceOf(CannotCreateTransactionException.class);
        verify(processor, times(1)).process(any());
    }

    @Test
    @DisplayName("다시 해도 실패할 오류는 INVALID_PAYLOAD 보류로 남기고 넘어간다 (뒤의 메시지를 막지 않는다)")
    void poisonMessage() {
        when(processor.process(any())).thenThrow(new DataIntegrityViolationException("bad")).thenReturn(ReadingResult.PENDING);
        assertThat(receive()).isEqualTo(ReadingResult.PENDING);
        ArgumentCaptor<Reading> sent = ArgumentCaptor.forClass(Reading.class);
        verify(processor, times(2)).process(sent.capture());
        assertThat(sent.getAllValues()).extracting(Reading::valid).containsExactly(true, false);
        assertThat(sent.getAllValues().get(1).raw()).isEqualTo(new String(OK, StandardCharsets.UTF_8));
    }

    private ReadingResult receive() {
        return receiver.receive("scale/1/7/reading", OK);
    }
}

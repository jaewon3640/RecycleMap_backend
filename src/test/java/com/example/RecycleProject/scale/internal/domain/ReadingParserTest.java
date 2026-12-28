package com.example.RecycleProject.scale.internal.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 토픽 + 본문 → Reading. 어떤 입력에도 예외 없이 valid = false 로 끝나야 한다 (예외 = ACK 못 함 = 끝없는 재수신). */
class ReadingParserTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2027, 5, 3, 10, 36);
    private static final String OK = """
            {"messageId":"m-1","scaleId":7,"plate":"12가3456","grossKg":15200.0,"tareKg":14000,"measuredAt":"2027-05-03T10:35:00+09:00"}""";

    @Test
    @DisplayName("정상 메시지: 값을 그대로 읽고 무게는 소수 1자리로 맞춘다")
    void valid() {
        Reading r = parse(OK);
        assertThat(r.valid()).isTrue();
        assertThat(r.messageId()).isEqualTo("m-1");
        assertThat(r.processorId()).isEqualTo(30);
        assertThat(r.scaleId()).isEqualTo(7);
        assertThat(r.plate()).isEqualTo("12가3456");
        assertThat(r.netKg()).isEqualByComparingTo("1200.0");
        assertThat(r.tareKg().scale()).isEqualTo(1);
        assertThat(r.measuredAt()).isEqualTo(LocalDateTime.of(2027, 5, 3, 10, 35));
    }

    @Test
    @DisplayName("다른 시간대로 와도 서울 시각으로 바꾼다 (UTC 20:00 = 다음 날 05:00)")
    void zone() {
        assertThat(parse(OK.replace("2027-05-03T10:35:00+09:00", "2027-05-02T20:00:00Z")).measuredAt())
                .isEqualTo(LocalDateTime.of(2027, 5, 3, 5, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"grossKg\":15200.0 → \"grossKg\":13000.0",      // tare > gross
            "\"grossKg\":15200.0 → \"grossKg\":-1",
            "\"tareKg\":14000 → \"tareKg\":-0.1",
            "\"grossKg\":15200.0 → \"grossKg\":\"15200\"",  // 문자열
            "\"grossKg\":15200.0 → \"grossKg\":15200.05",      // 반올림해서 받지 않는다
            "\"grossKg\":15200.0 → \"grossKg\":1e400000000",   // 펼치면 메모리가 터지는 값
            "\"grossKg\":15200.0, → ",
            "\"plate\":\"12가3456\" → \"plate\":\"  \"",
            "\"plate\":\"12가3456\" → \"plate\":\"123456789012345678901\"",
            "\"scaleId\":7 → \"scaleId\":7.5",
            "+09:00 → ",                                           // offset 없는 시각
            "2027-05-03T → 9999-05-03T",
            "2027-05-03T → 2027-13-03T"})
    @DisplayName("값 오류: valid = false, messageId 는 살린다")
    void invalidValues(String change) {
        String[] c = change.split(" → ", -1);
        assertThat(OK).contains(c[0]);
        Reading r = parse(OK.replace(c[0], c[1]));
        assertThat(r.valid()).isFalse();
        assertThat(r.messageId()).isEqualTo("m-1");
        assertThat(r.netKg()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "null", "[]", "\"text\"", "{\"messageId\":\"m\"} extra", "{\"messageId\":\"\"}", "{\"messageId\":12}"})
    @DisplayName("깨진 JSON · messageId 없음: invalid- + SHA-256 앞 32자, 같은 원문이면 같은 번호")
    void broken(String raw) {
        Reading r = parse(raw);
        assertThat(r.valid()).isFalse();
        assertThat(r.raw()).isEqualTo(raw);
        assertThat(r.messageId()).matches("invalid-[0-9a-f]{32}").isEqualTo(parse(raw).messageId()).isNotEqualTo(parse(raw + " ").messageId());
        assertThat(r.scaleId()).isEqualTo(7); // 토픽 값으로 채워 계근기별 필터에 보이게 한다
    }

    @Test
    @DisplayName("SHA-256 앞 32자: 알려진 값과 같다")
    void knownHash() {
        assertThat(parse("abc").messageId()).isEqualTo("invalid-ba7816bf8f01cfea414140de5dae2223");
    }

    @Test
    @DisplayName("messageId 65자는 컬럼에 안 들어가므로 새 번호를 만들고, 토픽 번호가 틀리면 처리 회사 0 으로 남긴다")
    void longIdAndBadTopic() {
        assertThat(parse(OK.replace("m-1", "x".repeat(65))).messageId()).startsWith("invalid-");
        Reading r = ReadingParser.parse("scale/abc/7/reading", OK.getBytes(StandardCharsets.UTF_8), NOW);
        assertThat(r.valid()).isFalse();
        assertThat(r.processorId()).isZero();
    }

    private static Reading parse(String body) {
        return ReadingParser.parse("scale/30/7/reading", body.getBytes(StandardCharsets.UTF_8), NOW);
    }
}

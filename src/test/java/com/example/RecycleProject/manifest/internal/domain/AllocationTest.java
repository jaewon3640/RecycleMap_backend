package com.example.RecycleProject.manifest.internal.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/** 트럭 순중량을 신고량 비율로 나누기 (docs/mqtt-api-contract.md §5b-2). */
class AllocationTest {

    @ParameterizedTest(name = "{0}kg 을 {1} 로 → {2}")
    @CsvSource({
            "1200.0, 1200,           1200.0",
            "1200.0, 700 500,        700.0 500.0",
            "1000.0, 100 100 100,    333.3 333.3 333.4",   // 나머지는 마지막
            "2000.0, 100 100 100,    666.7 666.7 666.6",
            "0.2,    10 10 10 10,    0.0 0.0 0.0 0.2",     // 반올림하면 0.1 + 0.1 + 0.1 - 0.1 이 되는 경우
            "0.0,    10 20,          0.0 0.0"})
    void split(BigDecimal net, String declared, String expected) {
        assertThat(Allocation.split(net, kg(declared))).containsExactlyElementsOf(kg(expected));
    }

    @Test
    @DisplayName("무작위 5000회: 합계 = 트럭 순중량, 음수 없음")
    void sumIsPreserved() {
        Random random = new Random(20261228);
        for (int i = 0; i < 5000; i++) {
            BigDecimal net = BigDecimal.valueOf(random.nextInt(i % 2 == 0 ? 20 : 300_000), 1);
            List<BigDecimal> declared = new ArrayList<>();
            for (int k = random.nextInt(8); k >= 0; k--) declared.add(BigDecimal.valueOf(1 + random.nextInt(50_000), 1));
            List<BigDecimal> shares = Allocation.split(net, declared);
            assertThat(shares).hasSameSizeAs(declared).allMatch(s -> s.signum() >= 0);
            assertThat(shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(net);
        }
    }

    private static List<BigDecimal> kg(String values) {
        return Arrays.stream(values.split(" ")).map(BigDecimal::new).toList();
    }
}

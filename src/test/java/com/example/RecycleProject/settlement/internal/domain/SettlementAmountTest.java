package com.example.RecycleProject.settlement.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.manifest.ProcessedManifest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 금액 반올림 · 단가 선택 · 인계서 1건의 원장 3행 (계약 §0, §1). DB 없이 돈다. */
class SettlementAmountTest {

    private static final YearMonth PERIOD = YearMonth.of(2026, 12);

    @ParameterizedTest(name = "{0}kg × {1}원/톤 = {2}원")
    @DisplayName("금액 = round(netKg / 1000 × 단가), HALF_UP")
    @CsvSource({
            "1200.0, 150000, 180000",   // 나누어떨어짐
            "0.0,    150000, 0",
            "100.0,  5,      1",        // 0.5 → 올림
            "100.0,  4,      0",        // 0.4 → 버림
            "300.0,  5,      2",        // 1.5 → 2
            "500.0,  5,      3",        // 2.5 → 3 (은행가 반올림이면 2)
            "0.1,    4999,   0",        // 0.4999
            "0.1,    5000,   1",        // 0.5
            "1234.5, 77777,  96016",    // 96015.7065
            "333.3,  100000, 33330",
            "999999999.9, 180000, 179999999982"
    })
    void rounding(BigDecimal kg, long price, long expected) {
        assertThat(Settlements.amount(kg, price)).isEqualTo(expected);
    }

    @Test
    @DisplayName("단가: 처리일 당일부터 적용, 가장 최근 것, 시작 전이면 없음, 종류 · 역할이 다르면 없음")
    void priceSelection() {
        PriceBook book = new PriceBook(List.of(
                UnitPrice.of(1L, CompanyRole.EMITTER, 200, LocalDate.of(2026, 12, 15)),
                UnitPrice.of(1L, CompanyRole.EMITTER, 100, LocalDate.of(2026, 12, 1))));

        assertThat(book.priceOn(1L, CompanyRole.EMITTER, LocalDate.of(2026, 11, 30))).isEmpty();
        assertThat(book.priceOn(1L, CompanyRole.EMITTER, LocalDate.of(2026, 12, 1))).contains(100L);
        assertThat(book.priceOn(1L, CompanyRole.EMITTER, LocalDate.of(2026, 12, 14))).contains(100L);
        assertThat(book.priceOn(1L, CompanyRole.EMITTER, LocalDate.of(2026, 12, 15))).contains(200L);
        assertThat(book.priceOn(1L, CompanyRole.PROCESSOR, LocalDate.of(2026, 12, 15))).isEmpty();
        assertThat(book.priceOn(2L, CompanyRole.EMITTER, LocalDate.of(2026, 12, 15))).isEmpty();
    }

    @Test
    @DisplayName("인계서 1건 → 배출 CHARGE + · 운반 PAYABLE - · 처리 PAYABLE -, 단가가 하나라도 없으면 한 행도 만들지 않는다")
    void settle() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        UnitPrice emitter = UnitPrice.of(1L, CompanyRole.EMITTER, 150000, start);
        UnitPrice transporter = UnitPrice.of(1L, CompanyRole.TRANSPORTER, 50000, start);
        UnitPrice processor = UnitPrice.of(1L, CompanyRole.PROCESSOR, 80000, start);
        ProcessedManifest m = new ProcessedManifest(100L, 10L, 20L, 30L, 1L, new BigDecimal("1200.0"), LocalDateTime.of(2026, 12, 3, 10, 0));

        assertThat(new PriceBook(List.of(emitter, transporter, processor)).settle(m, PERIOD).orElseThrow()).containsExactly(
                NewLedgerEntry.settled(10L, LedgerType.CHARGE, 180000, 100L, PERIOD),
                NewLedgerEntry.settled(20L, LedgerType.PAYABLE, -60000, 100L, PERIOD),
                NewLedgerEntry.settled(30L, LedgerType.PAYABLE, -96000, 100L, PERIOD));
        assertThat(new PriceBook(List.of(emitter, transporter)).settle(m, PERIOD)).isEmpty();
    }

    @ParameterizedTest
    @DisplayName("기간은 YYYY-MM 만")
    @ValueSource(strings = {"2026-13", "2026-00", "2026-1", "202612", "2026-12-01", "abcd-ef", ""})
    void badPeriod(String value) {
        assertThatThrownBy(() -> Settlements.period(value, "period")).isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("금액은 원 단위 정수만: 100.0 은 받고 100.5 · 상한 초과 · null 은 거절")
    void won() {
        assertThat(Settlements.won(new BigDecimal("100.0"), "amount")).isEqualTo(100);
        assertThat(Settlements.won(new BigDecimal("-3E+2"), "amount")).isEqualTo(-300);
        assertThatThrownBy(() -> Settlements.won(new BigDecimal("100.5"), "amount")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Settlements.won(new BigDecimal("1E+30"), "amount")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Settlements.won(null, "amount")).isInstanceOf(ApiException.class);
    }
}

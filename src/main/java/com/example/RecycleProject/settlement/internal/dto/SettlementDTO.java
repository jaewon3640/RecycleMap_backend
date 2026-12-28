package com.example.RecycleProject.settlement.internal.dto;

import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.settlement.internal.domain.LedgerType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 정산 API 요청·응답 (docs/w5-api-contract.md §2, §2b, §2c). 필드 이름은 계약 그대로다. */
public final class SettlementDTO {

    private SettlementDTO() {
    }

    // ── 요청 ── (금액은 BigDecimal 로 받는다: long 으로 받으면 Jackson 이 1.5 를 1 로 조용히 자른다)
    public record PriceRequest(Long wasteTypeId, CompanyRole partyRole, BigDecimal pricePerTon, LocalDate validFrom) {
    }

    public record MoneyItem(Long companyId, BigDecimal amount, String memo) {
    }

    public record MoneyRequest(List<MoneyItem> items) {
    }

    public record AdjustRequest(Long companyId, BigDecimal amount, String period, String memo) {
    }

    // ── 응답 ──
    public record PriceView(Long id, WasteTypeView wasteType, CompanyRole partyRole, long pricePerTon, LocalDate validFrom) {
    }

    public record Skipped(Long manifestId, String reason) {
    }

    public record RunResult(String period, RunStatus status, int manifestCount, int ledgerCount,
                            List<Skipped> skipped, boolean rerun, long elapsedMs) {
    }

    public enum RunStatus {
        RUNNING, DONE, FAILED
    }

    public record RunView(String period, RunStatus status, int manifestCount, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record CompanyRef(Long id, String name, CompanyRole role) {
    }

    public record LedgerEntry(Long id, CompanyRef company, LedgerType type, long amount, Long manifestId,
                              String period, String memo, OffsetDateTime createdAt) {
    }

    public record LedgerPage(List<LedgerEntry> items, String nextCursor) {
    }

    public enum BalanceSource {
        LEDGER, SNAPSHOT
    }

    public record BalanceView(CompanyRef company, long balance, BalanceSource source, OffsetDateTime asOf) {
    }

    public record ClosingBalance(String period, long closingBalance) {
    }

    /** 금액은 모두 부호를 붙인 값이라 balance = charge + payable + paid + received + adjust (그 달 순변동, §2b-2). */
    public record SummaryRow(CompanyRef company, BigDecimal netKg, long charge, long payable, long paid, long received,
                             long adjust, long balance, long closingBalance) {
    }

    public record SummaryTotals(long charge, long payable, long platformMargin) {
    }

    public record Summary(String period, List<SummaryRow> rows, SummaryTotals totals) {
    }

    /** 지급 · 입금 · 조정 응답. replayed = 같은 키로 이미 처리된 요청의 응답을 다시 준 것. */
    public record WriteResult(List<Long> ledgerIds, boolean replayed) {
    }

    public record Mismatch(Long companyId, long ledgerSum, long snapshot, boolean fixed) {
    }

    public record ReconcileResult(int checked, List<Mismatch> mismatches) {
    }
}

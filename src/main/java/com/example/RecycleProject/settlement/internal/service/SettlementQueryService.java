package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.manifest.ManifestSettlementPort;
import com.example.RecycleProject.settlement.internal.domain.LedgerType;
import com.example.RecycleProject.settlement.internal.domain.Settlements;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.BalanceSource;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.CompanyRef;
import com.example.RecycleProject.settlement.internal.repository.BalanceRepository;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository.CompanyManifest;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository.CompanySum;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository.CompanyTypeSum;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository.PeriodSum;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 원장 · 잔액 · 추이 · 요약 조회. 관리자는 전체, 다른 역할은 companyId 를 무시하고 자기 회사만. */
@Service
@Transactional(readOnly = true)
public class SettlementQueryService {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    private static final int DEFAULT_HISTORY_MONTHS = 12;
    private static final int MAX_HISTORY_MONTHS = 24;
    private static final int NET_KG_BATCH = 1000;
    private static final BigDecimal ZERO_KG = new BigDecimal("0.0");

    private final LedgerRepository ledgerRepository;
    private final BalanceRepository balanceRepository;
    private final CompanyQueryPort companyQueryPort;
    private final ManifestSettlementPort manifestPort;
    private final BalanceSource balanceSource;

    /** 잔액 출처 기본값은 스냅샷 (docs/w5-settlement-experiments.md 2단계 결과). LEDGER 로 바꾸면 원장 합으로 답한다. */
    public SettlementQueryService(LedgerRepository ledgerRepository, BalanceRepository balanceRepository,
                                  CompanyQueryPort companyQueryPort, ManifestSettlementPort manifestPort,
                                  @Value("${settlement.balance-source:SNAPSHOT}") BalanceSource balanceSource) {
        this.ledgerRepository = ledgerRepository;
        this.balanceRepository = balanceRepository;
        this.companyQueryPort = companyQueryPort;
        this.manifestPort = manifestPort;
        this.balanceSource = balanceSource;
    }

    public SettlementDTO.LedgerPage ledger(Long companyId, String periodParam, String typeParam, String cursor, Integer size,
                                           AuthenticatedActor actor) {
        Long company = scope(companyId, actor);
        YearMonth period = isBlank(periodParam) ? null : Settlements.period(periodParam, "period");
        LedgerType type = parseType(typeParam);
        int pageSize = (size == null) ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) throw Settlements.invalid("size 는 1 이상 " + MAX_SIZE + " 이하입니다.");

        List<LedgerRepository.Row> rows = ledgerRepository.findPage(company, period, type, parseCursor(cursor), pageSize + 1);
        boolean hasNext = rows.size() > pageSize; // 한 건 더 읽어서 다음 페이지가 있는지 본다
        List<LedgerRepository.Row> page = hasNext ? rows.subList(0, pageSize) : rows;
        Map<Long, CompanyRef> companies = companies(page.stream().map(LedgerRepository.Row::companyId).toList());
        return new SettlementDTO.LedgerPage(
                page.stream().map(r -> new SettlementDTO.LedgerEntry(r.id(), companies.get(r.companyId()), r.type(), r.amount(),
                        r.manifestId(), r.period(), r.memo(), Settlements.toOffset(r.createdAt()))).toList(),
                hasNext ? String.valueOf(page.get(page.size() - 1).id()) : null);
    }

    /** 회사를 정하면 그 회사 1줄 (원장이 없으면 0), 아니면 원장이 있는 모든 회사. */
    public List<SettlementDTO.BalanceView> balances(Long companyId, AuthenticatedActor actor) {
        Long company = scope(companyId, actor);
        LocalDateTime now = Settlements.now();
        List<BalanceRepository.Snapshot> rows;
        if (company == null) {
            rows = (balanceSource == BalanceSource.SNAPSHOT) ? balanceRepository.findAll()
                    : ledgerRepository.sumByCompany().stream().map(s -> new BalanceRepository.Snapshot(s.companyId(), s.sum(), now)).toList();
        } else if (balanceSource == BalanceSource.SNAPSHOT) {
            rows = List.of(balanceRepository.find(company).orElse(new BalanceRepository.Snapshot(company, 0, now)));
        } else {
            rows = List.of(new BalanceRepository.Snapshot(company, ledgerRepository.sum(company), now));
        }
        Map<Long, CompanyRef> companies = companies(rows.stream().map(BalanceRepository.Snapshot::companyId).toList());
        return rows.stream().filter(r -> companies.containsKey(r.companyId())) // 관리자가 없는 회사 id 를 준 경우 빈 목록
                .map(r -> new SettlementDTO.BalanceView(companies.get(r.companyId()), r.balance(), balanceSource, Settlements.toOffset(r.updatedAt())))
                .toList();
    }

    /** 월말 누적 잔액: from ~ to 의 모든 달, 오래된 순. 원장이 없는 달은 직전 값을 잇는다 (계약 §2c-1 · 2). */
    public List<SettlementDTO.ClosingBalance> history(Long companyId, String fromParam, String toParam, AuthenticatedActor actor) {
        Long company = scope(companyId, actor);
        if (company == null) throw Settlements.invalid("companyId 는 필수입니다.");
        if (isBlank(fromParam) != isBlank(toParam)) throw Settlements.invalid("from 과 to 는 함께 주거나 함께 생략해야 합니다.");
        YearMonth to = isBlank(toParam) ? Settlements.currentPeriod() : Settlements.period(toParam, "to");
        YearMonth from = isBlank(fromParam) ? to.minusMonths(DEFAULT_HISTORY_MONTHS - 1) : Settlements.period(fromParam, "from");
        if (from.isAfter(to)) throw Settlements.invalid("from 은 to 보다 늦을 수 없습니다.");
        if (ChronoUnit.MONTHS.between(from, to) + 1 > MAX_HISTORY_MONTHS) {
            throw Settlements.invalid("범위는 최대 " + MAX_HISTORY_MONTHS + "개월입니다.");
        }

        Map<YearMonth, Long> changes = new HashMap<>();
        long balance = 0; // from 직전 달까지의 누적
        for (PeriodSum s : ledgerRepository.sumByPeriodUntil(company, to)) {
            if (s.period().isBefore(from)) balance += s.sum();
            else changes.put(s.period(), s.sum());
        }
        List<SettlementDTO.ClosingBalance> result = new ArrayList<>();
        for (YearMonth month = from; !month.isAfter(to); month = month.plusMonths(1)) {
            balance += changes.getOrDefault(month, 0L);
            result.add(new SettlementDTO.ClosingBalance(month.toString(), balance));
        }
        return result;
    }

    /** 회사별 한 줄: 그 달 원장이 있거나 월말 누적 잔액이 0 이 아닌 회사 (계약 §2c-3), 회사 id 순. */
    public SettlementDTO.Summary summary(String periodParam) {
        YearMonth period = Settlements.period(periodParam, "period");
        Map<Long, Map<LedgerType, Long>> sums = new HashMap<>();
        for (CompanyTypeSum s : ledgerRepository.sumByCompanyAndType(period)) {
            sums.computeIfAbsent(s.companyId(), k -> new EnumMap<>(LedgerType.class)).put(s.type(), s.sum());
        }
        Map<Long, Long> closing = new TreeMap<>();
        for (CompanySum s : ledgerRepository.sumByCompanyUntil(period)) {
            if (s.sum() != 0 || sums.containsKey(s.companyId())) closing.put(s.companyId(), s.sum());
        }
        Map<Long, BigDecimal> netKg = netKgByCompany(period);
        Map<Long, CompanyRef> companies = companies(closing.keySet());

        List<SettlementDTO.SummaryRow> rows = new ArrayList<>();
        closing.forEach((companyId, closingBalance) -> {
            Map<LedgerType, Long> t = sums.getOrDefault(companyId, Map.of());
            rows.add(new SettlementDTO.SummaryRow(companies.get(companyId), netKg.getOrDefault(companyId, ZERO_KG),
                    t.getOrDefault(LedgerType.CHARGE, 0L), t.getOrDefault(LedgerType.PAYABLE, 0L), t.getOrDefault(LedgerType.PAYMENT, 0L),
                    t.getOrDefault(LedgerType.RECEIPT, 0L), t.getOrDefault(LedgerType.ADJUST, 0L),
                    t.values().stream().mapToLong(Long::longValue).sum(), closingBalance));
        });
        long charge = rows.stream().mapToLong(SettlementDTO.SummaryRow::charge).sum();
        long payable = rows.stream().mapToLong(SettlementDTO.SummaryRow::payable).sum();
        return new SettlementDTO.Summary(period.toString(), rows, new SettlementDTO.SummaryTotals(charge, payable, charge + payable));
    }

    /** 처리량은 원장에 없으므로 그 달에 정산된 인계서의 계근값을 포트로 읽어 회사별로 더한다. */
    private Map<Long, BigDecimal> netKgByCompany(YearMonth period) {
        List<CompanyManifest> pairs = ledgerRepository.findSettledPairs(period);
        List<Long> ids = new ArrayList<>(new TreeSet<>(pairs.stream().map(CompanyManifest::manifestId).toList()));
        Map<Long, BigDecimal> byManifest = new HashMap<>();
        for (int i = 0; i < ids.size(); i += NET_KG_BATCH) {
            byManifest.putAll(manifestPort.findNetKg(ids.subList(i, Math.min(i + NET_KG_BATCH, ids.size()))));
        }
        return pairs.stream().collect(Collectors.toMap(CompanyManifest::companyId, p -> byManifest.get(p.manifestId()), BigDecimal::add));
    }

    /** 조회 범위의 회사. null = 전체(관리자가 companyId 를 주지 않음). */
    private static Long scope(Long companyId, AuthenticatedActor actor) {
        if (actor.isAdmin()) return companyId;
        if (actor.companyId() == null) throw new ApiException(ErrorCode.ACCESS_DENIED, "소속 사업장이 없습니다.");
        return actor.companyId();
    }

    private Map<Long, CompanyRef> companies(Collection<Long> ids) {
        return companyQueryPort.findCompanies(new TreeSet<>(ids)).values().stream()
                .collect(Collectors.toMap(CompanyView::id, c -> new CompanyRef(c.id(), c.name(), c.role())));
    }

    private static LedgerType parseType(String value) {
        if (isBlank(value)) return null;
        try {
            return LedgerType.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw Settlements.invalid("type 값 '" + value + "' 은(는) 유효하지 않습니다.");
        }
    }

    private static long parseCursor(String cursor) {
        if (isBlank(cursor)) return Long.MAX_VALUE;
        try {
            long id = Long.parseLong(cursor);
            if (id < 1) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException e) {
            throw Settlements.invalid("cursor 값이 올바르지 않습니다.");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

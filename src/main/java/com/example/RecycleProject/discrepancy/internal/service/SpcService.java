package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.discrepancy.internal.config.DiscrepancySettings;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancies;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyMethod;
import com.example.RecycleProject.discrepancy.internal.domain.JudgedManifest;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.judgement.Baseline;
import com.example.RecycleProject.discrepancy.internal.judgement.ControlChart.Mark;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository.MethodCount;
import com.example.RecycleProject.discrepancy.internal.service.GeneratorJudge.JudgedHistory;
import com.example.RecycleProject.manifest.ManifestDiscrepancyPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 배출자 관리도와 요약. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class SpcService {

    private static final int DEFAULT_MONTHS = 12;
    private static final int MAX_MONTHS = 24;

    private final GeneratorJudge judge;
    private final ManifestDiscrepancyPort manifestPort;
    private final DiscrepancyRepository discrepancyRepository;
    private final CompanyQueryPort companyQueryPort;
    private final DiscrepancySettings settings;

    /**
     * 관리도. 저장된 기준선이 아니라 지금 이력으로 다시 판정한다: 점과 한계선이 늘 같은 데이터에서 나오고, 대사 잡을 돌리기 전에도 볼 수 있다.
     * from · to 는 보여 줄 점만 고른다. 기준선과 연속(Rule 2)은 전체 이력으로 계산한다.
     */
    public DiscrepancyDTO.ChartView chart(Long generatorId, String fromParam, String toParam, AuthenticatedActor actor) {
        companyQueryPort.findCompany(generatorId).filter(c -> c.role() == CompanyRole.EMITTER)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "배출 회사를 찾을 수 없습니다."));
        DiscrepancyAccess.requireAdminOrOwner(actor, generatorId);
        if (Discrepancies.isBlank(fromParam) != Discrepancies.isBlank(toParam)) {
            throw Discrepancies.invalid("from 과 to 는 함께 주거나 함께 생략해야 합니다.");
        }
        YearMonth to = Discrepancies.isBlank(toParam) ? Discrepancies.currentPeriod() : Discrepancies.period(toParam, "to");
        YearMonth from = Discrepancies.isBlank(fromParam) ? to.minusMonths(DEFAULT_MONTHS - 1) : Discrepancies.period(fromParam, "from");
        if (from.isAfter(to)) throw Discrepancies.invalid("from 은 to 보다 늦을 수 없습니다.");
        if (ChronoUnit.MONTHS.between(from, to) + 1 > MAX_MONTHS) throw Discrepancies.invalid("범위는 최대 " + MAX_MONTHS + "개월입니다.");

        JudgedHistory history = judge.judge(Set.of(generatorId)).get(generatorId);
        if (history == null) return new DiscrepancyDTO.ChartView(generatorId, null, List.of());
        LocalDateTime start = from.atDay(1).atStartOfDay();
        LocalDateTime end = to.plusMonths(1).atDay(1).atStartOfDay();
        List<DiscrepancyDTO.ChartPoint> points = new ArrayList<>();
        for (int i = 0; i < history.judged().size(); i++) {
            JudgedManifest j = history.judged().get(i);
            LocalDateTime at = j.manifest().weighedAt();
            if (at.isBefore(start) || !at.isBefore(end)) continue;
            Mark mark = history.marks().get(i);
            points.add(new DiscrepancyDTO.ChartPoint(j.manifest().id(), Discrepancies.toOffset(at), j.errorRate(),
                    mark.rule1(), mark.rule2(), mark.inBaseline()));
        }
        return new DiscrepancyDTO.ChartView(generatorId, view(history.baseline()), points);
    }

    /** 배출자별 한 줄, 회사 id 순. points 는 그 달 대상 건수, 방식별 건수는 대사 잡이 저장한 불일치 행 수 (잡을 돌리기 전에는 0). 기준선 상태는 그 달이 아니라 전체 이력으로 본다. */
    public List<DiscrepancyDTO.SummaryRow> summary(String periodParam) {
        YearMonth period = Discrepancies.period(periodParam, "period");
        Map<Long, Integer> points = manifestPort.countWeighed(period.atDay(1).atStartOfDay(), period.plusMonths(1).atDay(1).atStartOfDay());
        Map<Long, Map<DiscrepancyMethod, Integer>> counts = new HashMap<>();
        for (MethodCount c : discrepancyRepository.countByGeneratorAndMethod(period)) {
            counts.computeIfAbsent(c.generatorId(), k -> new EnumMap<>(DiscrepancyMethod.class)).put(c.method(), c.count());
        }
        Set<Long> generatorIds = new TreeSet<>(points.keySet());
        generatorIds.addAll(counts.keySet());
        Map<Long, CompanyView> companies = companyQueryPort.findCompanies(generatorIds);
        Map<Long, Integer> history = manifestPort.countHistory(generatorIds);
        return generatorIds.stream().map(id -> {
            Map<DiscrepancyMethod, Integer> c = counts.getOrDefault(id, Map.of());
            int baselineCount = history.getOrDefault(id, 0);
            return new DiscrepancyDTO.SummaryRow(id, companies.get(id).name(), points.getOrDefault(id, 0),
                    c.getOrDefault(DiscrepancyMethod.SPC_RULE1, 0), c.getOrDefault(DiscrepancyMethod.SPC_RULE2, 0), c.getOrDefault(DiscrepancyMethod.FIXED, 0),
                    baselineCount >= settings.baselineN(), baselineCount);
        }).toList();
    }

    private static DiscrepancyDTO.BaselineView view(Baseline b) {
        return b == null ? null : new DiscrepancyDTO.BaselineView(b.n(), b.centerLine(), b.sigma(), b.ucl(), b.lcl());
    }
}

package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.discrepancy.internal.config.DiscrepancySettings;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyMethod;
import com.example.RecycleProject.discrepancy.internal.domain.JudgedManifest;
import com.example.RecycleProject.discrepancy.internal.judgement.Baseline;
import com.example.RecycleProject.discrepancy.internal.judgement.ControlChart;
import com.example.RecycleProject.discrepancy.internal.judgement.ControlChart.Mark;
import com.example.RecycleProject.discrepancy.internal.judgement.ErrorRate;
import com.example.RecycleProject.manifest.ManifestDiscrepancyPort;
import com.example.RecycleProject.manifest.WeighedManifest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 배출자의 전체 이력을 읽어 세 방식으로 판정한다. 대사 잡과 관리도 API 가 같은 코드를 쓴다. */
@Component
@RequiredArgsConstructor
public class GeneratorJudge {

    /** judged 는 계근 시각 오름차순, marks 와 같은 순서. baseline 은 기준 건수가 모자라면 null. */
    public record JudgedHistory(Baseline baseline, List<JudgedManifest> judged, List<Mark> marks) {
    }

    private final ManifestDiscrepancyPort manifestPort;
    private final DiscrepancySettings settings;

    /** 배출자 → 판정 결과. 대사 대상이 없는 배출자는 결과에 없다. */
    public Map<Long, JudgedHistory> judge(Collection<Long> generatorIds) {
        Map<Long, JudgedHistory> result = new HashMap<>();
        manifestPort.findHistory(generatorIds).forEach((generatorId, history) -> result.put(generatorId, judge(history)));
        return result;
    }

    private JudgedHistory judge(List<WeighedManifest> history) {
        List<BigDecimal> errorRates = history.stream().map(m -> ErrorRate.of(m.declaredKg(), m.netKg())).toList();
        ControlChart chart = ControlChart.judge(errorRates, settings.baselineN(), settings.runLength());
        List<JudgedManifest> judged = new ArrayList<>(history.size());
        for (int i = 0; i < history.size(); i++) {
            judged.add(new JudgedManifest(history.get(i), errorRates.get(i), methods(errorRates.get(i), chart.marks().get(i))));
        }
        return new JudgedHistory(chart.baseline(), judged, chart.marks());
    }

    private Set<DiscrepancyMethod> methods(BigDecimal errorRate, Mark mark) {
        Set<DiscrepancyMethod> methods = EnumSet.noneOf(DiscrepancyMethod.class);
        if (ErrorRate.exceeds(errorRate, settings.tolerance())) methods.add(DiscrepancyMethod.FIXED);
        if (mark.rule1()) methods.add(DiscrepancyMethod.SPC_RULE1);
        if (mark.rule2()) methods.add(DiscrepancyMethod.SPC_RULE2);
        return methods;
    }
}

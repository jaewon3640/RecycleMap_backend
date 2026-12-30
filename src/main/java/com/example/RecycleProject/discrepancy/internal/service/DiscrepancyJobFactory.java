package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.discrepancy.internal.domain.Discrepancies;
import com.example.RecycleProject.discrepancy.internal.domain.JudgedManifest;
import com.example.RecycleProject.discrepancy.internal.repository.BaselineRepository;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository;
import com.example.RecycleProject.manifest.ManifestDiscrepancyPort;
import com.example.RecycleProject.manifest.WeighedManifest;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemReader;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.DefaultTransactionAttribute;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 계근 대사 잡: 그 달 인계서 읽기 → 배출자 전체 이력으로 판정 → 새로 걸린 것만 쓰기. {@link #CHUNK} 건마다 커밋한다.
 * 실행마다 새로 만든다: 읽은 위치와 판정 결과가 실행 하나에만 속하는 상태라서.
 */
@Component
@RequiredArgsConstructor
public class DiscrepancyJobFactory {

    static final int CHUNK = 100;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final ManifestDiscrepancyPort manifestPort;
    private final GeneratorJudge judge;
    private final BaselineRepository baselineRepository;
    private final DiscrepancyRepository discrepancyRepository;

    public Job discrepancyCheck(YearMonth period, long runId) {
        DefaultTransactionAttribute readCommitted = new DefaultTransactionAttribute();
        readCommitted.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED); // 잠금 뒤에 방금 수락된 클레임이 보여야 한다
        Step step = new StepBuilder("judgeManifests", jobRepository)
                .<JudgedManifest, JudgedManifest>chunk(CHUNK, transactionManager)
                .reader(new JudgedReader(period))
                .processor(j -> j.methods().isEmpty() ? null : j) // null = 정상이라 쓰지 않는다
                .writer(chunk -> discrepancyRepository.insertNew(chunk.getItems(), period, runId, Discrepancies.now()))
                .transactionAttribute(readCommitted)
                .build();
        return new JobBuilder("discrepancyCheck", jobRepository).start(step).build();
    }

    /** 그 달의 대상을 id 순으로 CHUNK 건씩 읽는다. 처음 나온 배출자는 전체 이력을 한 번만 읽어 판정하고 기준선을 저장한다. */
    private class JudgedReader implements ItemReader<JudgedManifest> {

        private final LocalDateTime from;
        private final LocalDateTime to;
        private final Queue<JudgedManifest> buffer = new ArrayDeque<>();
        private final Map<Long, JudgedManifest> verdicts = new HashMap<>(); // 인계서 id → 판정 (이 달 것만)
        private long lastId = 0;
        private boolean exhausted = false;

        JudgedReader(YearMonth period) {
            this.from = period.atDay(1).atStartOfDay();
            this.to = period.plusMonths(1).atDay(1).atStartOfDay();
        }

        @Override
        public JudgedManifest read() {
            if (buffer.isEmpty() && !exhausted) nextPage();
            return buffer.poll();
        }

        private void nextPage() {
            List<WeighedManifest> page = manifestPort.findWeighed(from, to, lastId, CHUNK);
            exhausted = page.size() < CHUNK;
            if (page.isEmpty()) return;
            lastId = page.get(page.size() - 1).id();
            // 판정이 없는 인계서의 배출자 = 처음 나왔거나, 잡이 도는 동안 새 계근이 들어온 배출자
            judge(page.stream().filter(m -> !verdicts.containsKey(m.id())).map(WeighedManifest::emitterId).collect(Collectors.toSet()));
            for (WeighedManifest m : page) {
                JudgedManifest verdict = verdicts.remove(m.id());
                if (verdict != null) buffer.add(verdict); // 없으면 읽는 사이에 반려된 것
            }
        }

        private void judge(Set<Long> generatorIds) {
            judge.judge(generatorIds).forEach((generatorId, history) -> {
                baselineRepository.save(generatorId, history.baseline(), Discrepancies.now());
                for (JudgedManifest j : history.judged()) {
                    LocalDateTime at = j.manifest().weighedAt();
                    if (!at.isBefore(from) && at.isBefore(to)) verdicts.put(j.manifest().id(), j);
                }
            });
        }
    }
}

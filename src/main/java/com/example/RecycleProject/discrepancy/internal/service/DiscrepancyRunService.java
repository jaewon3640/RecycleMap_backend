package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.discrepancy.internal.config.DiscrepancySettings;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancies;
import com.example.RecycleProject.discrepancy.internal.domain.RunStatus;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRunRepository;
import com.example.RecycleProject.manifest.ManifestDiscrepancyPort;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionException;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

/**
 * 계근 대사 실행. 월 정산(W5)과 같은 방식이다: 요청 스레드에서 끝까지 돌고, 일부러 @Transactional 이 없다
 * (실행권 RUNNING 은 바로 커밋돼야 다른 요청이 보고, Spring Batch 도 묶음마다 자기 트랜잭션을 연다).
 */
@Service
@RequiredArgsConstructor
public class DiscrepancyRunService {

    /** 이보다 오래된 RUNNING 은 앱이 도중에 꺼진 것으로 보고 넘겨받는다 (계약 §3). */
    static final Duration STALE_AFTER = Duration.ofMinutes(30);

    private final DiscrepancyRunRepository runRepository;
    private final DiscrepancyRepository discrepancyRepository;
    private final ManifestDiscrepancyPort manifestPort;
    private final DiscrepancyJobFactory jobFactory;
    private final DiscrepancySettings settings;
    private final JobLauncher jobLauncher;

    /** manifestCount · discrepancyCount 는 이번에 새로 찾은 수가 아니라 그 달 전체 수다 (다시 돌려도 같다). */
    public DiscrepancyDTO.RunResult run(String periodParam) {
        YearMonth period = Discrepancies.period(periodParam, "period");
        if (period.isAfter(Discrepancies.currentPeriod())) throw Discrepancies.invalid("미래 달은 대사할 수 없습니다.");

        LocalDateTime startedAt = Discrepancies.now();
        long runId = runRepository.start(period, settings.tolerance(), settings.baselineN(), startedAt, startedAt.minus(STALE_AFTER))
                .orElseThrow(() -> new ApiException(ErrorCode.DISCREPANCY_RUNNING));
        RunStatus status = RunStatus.FAILED;
        try {
            launch(period, runId);
            status = RunStatus.COMPLETED;
        } finally { // 실패해도 RUNNING 으로 남기지 않는다. 이미 커밋된 묶음은 그대로 두고, 다시 돌리면 나머지만 쓴다
            runRepository.finish(runId, status, manifestCount(period), discrepancyCount(period), Discrepancies.now());
        }
        return new DiscrepancyDTO.RunResult(runId, period.toString(), status, manifestCount(period), discrepancyCount(period),
                runRepository.existsBefore(period, runId));
    }

    public List<DiscrepancyDTO.RunView> runs(String periodParam) {
        return runRepository.findAll(Discrepancies.optionalPeriod(periodParam, "period")).stream()
                .map(r -> new DiscrepancyDTO.RunView(r.id(), r.period(), r.status(), r.tolerance(), r.baselineN(), r.manifestCount(),
                        r.discrepancyCount(), Discrepancies.toOffset(r.startedAt()), Discrepancies.toOffset(r.finishedAt())))
                .toList();
    }

    private int manifestCount(YearMonth period) {
        return manifestPort.countWeighed(period.atDay(1).atStartOfDay(), period.plusMonths(1).atDay(1).atStartOfDay())
                .values().stream().mapToInt(Integer::intValue).sum();
    }

    private int discrepancyCount(YearMonth period) {
        return (int) discrepancyRepository.count(new DiscrepancyRepository.Filter(period, null, null, null));
    }

    private void launch(YearMonth period, long runId) {
        JobParameters parameters = new JobParametersBuilder().addString("period", period.toString()).addLong("runId", runId).toJobParameters();
        JobExecution execution;
        try {
            execution = jobLauncher.run(jobFactory.discrepancyCheck(period, runId), parameters);
        } catch (JobExecutionException e) {
            throw new IllegalStateException("계근 대사 잡을 시작하지 못했습니다: " + period, e);
        }
        if (execution.getStatus() != BatchStatus.COMPLETED) {
            Throwable cause = execution.getAllFailureExceptions().stream().findFirst().orElse(null);
            throw new IllegalStateException("계근 대사 잡이 실패했습니다: " + period, cause);
        }
    }
}

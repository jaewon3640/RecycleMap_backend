package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.settlement.internal.domain.Settlements;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.RunStatus;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import com.example.RecycleProject.settlement.internal.repository.SettlementRunRepository;
import com.example.RecycleProject.settlement.internal.repository.SettlementRunRepository.Claim;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 월 정산 실행. 잡은 이 요청 스레드에서 끝까지 돌고 결과를 돌려준다.
 * 이 클래스에는 일부러 @Transactional 이 없다: 실행권(RUNNING)은 바로 커밋돼야 다른 요청이 보고,
 * Spring Batch 도 묶음마다 자기 트랜잭션을 연다.
 */
@Service
@RequiredArgsConstructor
public class SettlementRunService {

    private static final String NO_UNIT_PRICE = "NO_UNIT_PRICE";
    /** 이보다 오래된 RUNNING 은 앱이 도중에 꺼진 것으로 보고 다시 돌릴 수 있게 한다. */
    static final Duration STALE_AFTER = Duration.ofMinutes(30);

    private final SettlementRunRepository runRepository;
    private final LedgerRepository ledgerRepository;
    private final SettlementJobFactory jobFactory;
    private final JobLauncher jobLauncher;

    public SettlementDTO.RunResult run(String periodParam) {
        YearMonth period = Settlements.period(periodParam, "period");
        if (period.isAfter(Settlements.currentPeriod())) throw Settlements.invalid("미래 달은 정산할 수 없습니다.");

        long start = System.nanoTime();
        LocalDateTime startedAt = Settlements.now();
        Claim claim = runRepository.claim(period, startedAt, startedAt.minus(STALE_AFTER));
        if (claim == Claim.BUSY) throw new ApiException(ErrorCode.SETTLEMENT_RUNNING);

        RunStatus status = RunStatus.FAILED;
        try {
            List<SettlementDTO.Skipped> skipped = new ArrayList<>();
            launch(period, manifestId -> skipped.add(new SettlementDTO.Skipped(manifestId, NO_UNIT_PRICE)));
            status = RunStatus.DONE;
            LedgerRepository.SettledCount count = ledgerRepository.countSettled(period);
            return new SettlementDTO.RunResult(period.toString(), status, count.manifests(), count.rows(), skipped,
                    claim == Claim.RERUN, Duration.ofNanos(System.nanoTime() - start).toMillis());
        } finally { // 실패해도 RUNNING 으로 남기지 않는다. 이미 커밋된 묶음은 그대로 두고, 다시 돌리면 나머지만 쓴다
            runRepository.finish(period, startedAt, status, ledgerRepository.countSettled(period).manifests(), Settlements.now());
        }
    }

    public List<SettlementDTO.RunView> runs() {
        return runRepository.findAll().stream()
                .map(r -> new SettlementDTO.RunView(r.period(), r.status(), r.manifestCount(),
                        Settlements.toOffset(r.startedAt()), Settlements.toOffset(r.finishedAt())))
                .toList();
    }

    private void launch(YearMonth period, java.util.function.Consumer<Long> onNoPrice) {
        JobParameters parameters = new JobParametersBuilder()
                .addString("period", period.toString())
                .addString("runId", UUID.randomUUID().toString()) // 같은 달도 다시 돌릴 수 있게 실행마다 다른 JobInstance
                .toJobParameters();
        JobExecution execution;
        try {
            execution = jobLauncher.run(jobFactory.monthlySettlement(period, onNoPrice), parameters);
        } catch (org.springframework.batch.core.JobExecutionException e) {
            throw new IllegalStateException("월 정산 잡을 시작하지 못했습니다: " + period, e);
        }
        if (execution.getStatus() != BatchStatus.COMPLETED) {
            Throwable cause = execution.getAllFailureExceptions().stream().findFirst().orElse(null);
            throw new IllegalStateException("월 정산 잡이 실패했습니다: " + period, cause);
        }
    }
}

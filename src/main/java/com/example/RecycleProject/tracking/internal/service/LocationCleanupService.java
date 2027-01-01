package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.outbox.OutboxPort;
import com.example.RecycleProject.tracking.internal.config.TrackingSettings;
import com.example.RecycleProject.tracking.internal.domain.RouteSummary;
import com.example.RecycleProject.tracking.internal.domain.Tracks;
import com.example.RecycleProject.tracking.internal.repository.LocationPartitions;
import com.example.RecycleProject.tracking.internal.repository.LocationRepository;
import com.example.RecycleProject.tracking.internal.repository.RouteSummaryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionException;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * 정리 잡 (계약 §3, §3d-1): ① 앞으로 쓸 파티션 만들기 → ② 보존 기간이 지난 날 요약 → ③ 그 파티션 DROP → ④ 발행한 지 7일 지난 outbox 행 삭제.
 * 단계마다 "이미 된 것은 건너뛴다" 라서 두 번 돌리거나 도중에 죽었다 다시 돌려도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocationCleanupService {

    static final int OUTBOX_KEEP_DAYS = 7;
    private static final int OUTBOX_DELETE_BATCH = 1_000; // 나눠 지워 잠금과 트랜잭션을 짧게 한다

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final JobLauncher jobLauncher;
    private final LocationPartitions partitions;
    private final LocationRepository locationRepository;
    private final RouteSummaryRepository summaryRepository;
    private final TrackingSettings settings;
    private final OutboxPort outbox;

    public void run() {
        run(Tracks.today());
    }

    public void run(LocalDate today) {
        LocalDate keepFrom = today.minusDays(settings.retentionDays()); // 이날부터는 원본을 남긴다 (§3b-10)
        Job job = new JobBuilder("locationCleanup", jobRepository)
                .start(step("createPartitions", (contribution, context) -> {
                    partitions.create(today.plusDays(LocationPartitions.DAYS_AHEAD));
                    return RepeatStatus.FINISHED;
                }))
                .next(step("summarizeRoutes", summarize(keepFrom)))
                .next(step("dropPartitions", (contribution, context) -> {
                    log.info("[Tracking] 지운 파티션: {}", partitions.dropBefore(keepFrom));
                    return RepeatStatus.FINISHED;
                }))
                .next(step("deletePublishedOutbox", (contribution, context) -> { // 자정 기준이라 같은 날 몇 번을 돌려도 결과가 같다
                    int deleted = outbox.deletePublishedBefore(today.minusDays(OUTBOX_KEEP_DAYS).atStartOfDay(), OUTBOX_DELETE_BATCH);
                    contribution.incrementWriteCount(deleted);
                    return RepeatStatus.continueIf(deleted == OUTBOX_DELETE_BATCH);
                }))
                .build();
        JobExecution execution;
        try {
            execution = jobLauncher.run(job, new JobParametersBuilder().addLocalDate("today", today)
                    .addLong("startedAt", System.nanoTime()).toJobParameters());
        } catch (JobExecutionException e) {
            throw new IllegalStateException("위치 정리 잡을 시작하지 못했습니다: " + today, e);
        }
        if (execution.getStatus() != BatchStatus.COMPLETED) {
            throw new IllegalStateException("위치 정리 잡이 실패했습니다: " + today,
                    execution.getAllFailureExceptions().stream().findFirst().orElse(null));
        }
    }

    /** 한 번 부를 때마다 (차량, 날) 하나를 요약하고 커밋한다. 도중에 죽어도 끝난 것은 남고, 다시 돌리면 나머지만 한다. */
    private Tasklet summarize(LocalDate keepFrom) {
        Queue<LocationRepository.VehicleDay> todo = new ArrayDeque<>();
        boolean[] loaded = {false};
        return (contribution, context) -> {
            if (!loaded[0]) {
                todo.addAll(locationRepository.findUnsummarizedBefore(keepFrom));
                loaded[0] = true;
            }
            LocationRepository.VehicleDay day = todo.poll();
            if (day != null) {
                summaryRepository.insertIfAbsent(RouteSummary.of(day.vehicleId(), day.date(),
                        locationRepository.findTrack(day.vehicleId(), day.date())));
                contribution.incrementWriteCount(1);
            }
            return RepeatStatus.continueIf(!todo.isEmpty());
        };
    }

    private Step step(String name, Tasklet tasklet) {
        return new StepBuilder(name, jobRepository).tasklet(tasklet, transactionManager).build();
    }
}

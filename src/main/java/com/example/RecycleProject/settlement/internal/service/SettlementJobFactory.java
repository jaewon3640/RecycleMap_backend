package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.manifest.ManifestSettlementPort;
import com.example.RecycleProject.manifest.ProcessedManifest;
import com.example.RecycleProject.settlement.internal.domain.NewLedgerEntry;
import com.example.RecycleProject.settlement.internal.domain.PriceBook;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import com.example.RecycleProject.settlement.internal.repository.UnitPriceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemReader;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.YearMonth;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 월 정산 잡: 그 달 PROCESSED 인계서 읽기 → 단가 곱하기 → 원장 3행 쓰기. {@link #CHUNK} 건마다 커밋한다.
 * 실행마다 새로 만든다: 읽은 위치 · 단가표 · 건너뛴 목록이 실행 하나에만 속하는 상태라서.
 */
@Component
@RequiredArgsConstructor
public class SettlementJobFactory {

    static final int CHUNK = 500;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final ManifestSettlementPort manifestPort;
    private final UnitPriceRepository unitPriceRepository;
    private final LedgerRepository ledgerRepository;
    private final LedgerWriter ledgerWriter;

    /** @param onNoPrice 단가가 없어 건너뛴 인계서 id 를 받는다 */
    public Job monthlySettlement(YearMonth period, Consumer<Long> onNoPrice) {
        PriceBook prices = new PriceBook(unitPriceRepository.findByValidFromLessThanEqual(period.atEndOfMonth()));
        Step settle = new StepBuilder("settleManifests", jobRepository)
                .<ProcessedManifest, List<NewLedgerEntry>>chunk(CHUNK, transactionManager)
                .reader(new UnsettledReader(period))
                .processor(manifest -> {
                    Optional<List<NewLedgerEntry>> entries = prices.settle(manifest, period);
                    if (entries.isEmpty()) onNoPrice.accept(manifest.id());
                    return entries.orElse(null); // null = 이 건은 쓰지 않는다
                })
                .writer(chunk -> ledgerWriter.append(chunk.getItems().stream().flatMap(List::stream).toList()))
                .build();
        return new JobBuilder("monthlySettlement", jobRepository).start(settle).build();
    }

    /**
     * 그 달에 처리된 인계서 중 아직 원장에 없는 것 (계약 §2b-4). id 순으로 CHUNK 건씩 이어 읽는다.
     * 이미 정산된 인계서는 여기서 빠지므로 재실행해도 다시 계산하지 않는다. 두 번 쓰기의 최종 방어선은 원장의 UNIQUE.
     */
    private class UnsettledReader implements ItemReader<ProcessedManifest> {

        private final YearMonth period;
        private final Queue<ProcessedManifest> buffer = new ArrayDeque<>();
        private long lastId = 0;
        private boolean exhausted = false;

        UnsettledReader(YearMonth period) {
            this.period = period;
        }

        @Override
        public ProcessedManifest read() {
            while (buffer.isEmpty() && !exhausted) {
                List<ProcessedManifest> page = manifestPort.findProcessed(
                        period.atDay(1).atStartOfDay(), period.plusMonths(1).atDay(1).atStartOfDay(), lastId, CHUNK);
                exhausted = page.size() < CHUNK;
                if (page.isEmpty()) break;
                lastId = page.get(page.size() - 1).id();
                Set<Long> settled = ledgerRepository.findSettled(page.stream().map(ProcessedManifest::id).toList());
                page.stream().filter(m -> !settled.contains(m.id())).forEach(buffer::add);
            }
            return buffer.poll();
        }
    }
}

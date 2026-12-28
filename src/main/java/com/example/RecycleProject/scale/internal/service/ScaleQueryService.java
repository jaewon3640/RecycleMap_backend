package com.example.RecycleProject.scale.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.manifest.ManifestWeighingPort;
import com.example.RecycleProject.manifest.WeighedShare;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import com.example.RecycleProject.scale.internal.domain.Readings;
import com.example.RecycleProject.scale.internal.dto.ScaleDTO;
import com.example.RecycleProject.scale.internal.repository.ReadingLogRepository;
import com.example.RecycleProject.scale.internal.repository.ScaleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 계근기 목록 · 수신 현황. 검사 순서: 403 → 400 (읽을 대상이 없어 404 는 없다). */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ScaleQueryService {

    private final ScaleRepository scaleRepository;
    private final ReadingLogRepository logRepository;
    private final ManifestWeighingPort manifestPort;

    public List<ScaleDTO.ScaleView> scales(Long processorId, AuthenticatedActor actor) {
        return scaleRepository.findAll(ScaleAccess.scope(processorId, actor));
    }

    public ScaleDTO.FeedPage feed(Long processorId, Long scaleId, String resultParam, String cursor, Integer sizeParam,
                                  AuthenticatedActor actor) {
        Long processor = ScaleAccess.scope(processorId, actor);
        if (processor == null) throw Readings.invalid("관리자는 processorId 가 필수입니다.");
        ReadingResult result = ScaleAccess.parse(ReadingResult.class, resultParam, "result");
        int size = ScaleAccess.size(sizeParam);

        List<ReadingLogRepository.Row> rows = logRepository.findPage(processor, scaleId, result, ScaleAccess.cursor(cursor), size + 1);
        boolean hasNext = rows.size() > size; // 한 건 더 읽어서 다음 페이지가 있는지 본다
        List<ReadingLogRepository.Row> page = hasNext ? rows.subList(0, size) : rows;
        // 몫은 weighing 이 원본이다: 자동 매칭과 나중에 수동 매칭된 보류 건을 같은 방법으로 채운다 (중복 · 늦은 행에는 붙이지 않는다)
        Map<String, List<WeighedShare>> shares = manifestPort.findShares(page.stream().filter(ScaleQueryService::mayHaveShares)
                .map(ReadingLogRepository.Row::messageId).collect(Collectors.toSet()));
        return new ScaleDTO.FeedPage(page.stream().map(r -> item(r, mayHaveShares(r) ? shares.getOrDefault(r.messageId(), List.of()) : List.of())).toList(),
                hasNext ? String.valueOf(page.get(page.size() - 1).id()) : null);
    }

    private static boolean mayHaveShares(ReadingLogRepository.Row r) {
        return r.result() == ReadingResult.MATCHED || r.result() == ReadingResult.PENDING;
    }

    private static ScaleDTO.FeedItem item(ReadingLogRepository.Row r, List<WeighedShare> shares) {
        return new ScaleDTO.FeedItem(r.messageId(), r.scaleId(), r.plate(), r.netKg(),
                Readings.toOffset(r.measuredAt()), Readings.toOffset(r.receivedAt()), r.result(),
                shares.isEmpty() ? r.manifestIds() : shares.stream().map(WeighedShare::manifestId).toList(), shares,
                r.pendingId(), r.pendingStatus(), r.reason());
    }
}

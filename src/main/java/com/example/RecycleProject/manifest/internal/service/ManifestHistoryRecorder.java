package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.manifest.internal.domain.ManifestHistory;
import com.example.RecycleProject.manifest.internal.domain.ManifestStatusChanged;
import com.example.RecycleProject.manifest.internal.repository.ManifestHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 상태 변경 이벤트 → 이력 행. @EventListener 는 발행한 스레드·트랜잭션 안에서 바로 돈다.
 * 그래서 전이와 이력은 함께 커밋되고 함께 롤백된다 (@Async / AFTER_COMMIT 은 유실 가능이라 쓰지 않는다).
 */
@Component
@RequiredArgsConstructor
public class ManifestHistoryRecorder {

    private final ManifestHistoryRepository historyRepository;

    @EventListener
    public void on(ManifestStatusChanged event) {
        historyRepository.save(ManifestHistory.of(event));
    }
}

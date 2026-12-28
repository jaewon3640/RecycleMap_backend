package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.manifest.ManifestCancelled;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 인계서 모듈의 취소 이벤트 → PLANNED 배차에서 정지점 빼기 (계약 §4d).
 * @EventListener 는 발행한 스레드 · 트랜잭션 안에서 바로 돈다: 취소와 정지점 삭제는 함께 커밋되고 함께 롤백된다.
 */
@Component
@RequiredArgsConstructor
class ManifestCancelledListener {

    private final DispatchService dispatchService;

    @EventListener
    public void on(ManifestCancelled event) {
        dispatchService.onManifestCancelled(event.manifestId());
    }
}

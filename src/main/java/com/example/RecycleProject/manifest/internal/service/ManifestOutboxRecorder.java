package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.internal.domain.ManifestStatusChanged;
import com.example.RecycleProject.manifest.internal.domain.Manifests;
import com.example.RecycleProject.outbox.OutboxPort;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;

/** 상태 변경 이벤트 → outbox 행. {@link ManifestHistoryRecorder} 와 같이 전이와 한 트랜잭션이다 (계약 w7 §3b-1). */
@Component
@RequiredArgsConstructor
public class ManifestOutboxRecorder {

    /** from 은 생성이면 null */
    record Payload(Long manifestId, ManifestStatus from, ManifestStatus to, OffsetDateTime at) {
    }

    private final OutboxPort outbox;

    @EventListener
    public void on(ManifestStatusChanged event) {
        outbox.append(OutboxPort.MANIFEST, event.manifestId(), OutboxPort.MANIFEST_STATUS_CHANGED,
                new Payload(event.manifestId(), event.from(), event.to(), Manifests.toOffset(event.at())));
    }
}

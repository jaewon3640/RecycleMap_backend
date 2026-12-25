package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.manifest.ManifestStatus;

import java.time.LocalDateTime;

/**
 * 인계서 상태가 바뀌었다 (생성 = null → REQUESTED 포함).
 * ManifestHistoryRecorder 가 같은 트랜잭션 안에서 이력 행으로 남긴다 (유실 불가, pivot-logistics §8-2).
 */
public record ManifestStatusChanged(Long manifestId, ManifestStatus from, ManifestStatus to,
                                    Long actorUserId, String memo, LocalDateTime at) {
}

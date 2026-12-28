package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.manifest.ManifestStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.time.LocalDateTime;

/** 인계서 이력. 추가만 한다(@Immutable: Hibernate 가 UPDATE 하지 않는다). actor 는 auth 모듈이라 id 만 둔다. */
@Entity
@Immutable
@Table(name = "manifest_history")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ManifestHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "history_id")
    private Long id;

    @Column(name = "manifest_id", nullable = false)
    private Long manifestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status")
    private ManifestStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false)
    private ManifestStatus toStatus;

    @Column(name = "actor_user_id", nullable = false)
    private Long actorUserId;

    @Column(nullable = false)
    private LocalDateTime at;

    @Column(length = 500)
    private String memo;

    /** 화면은 memo 문구가 아니라 이 값으로 경고 행을 구분한다 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private HistoryKind kind;

    public static ManifestHistory of(ManifestStatusChanged event) {
        ManifestHistory h = new ManifestHistory();
        h.manifestId = event.manifestId();
        h.fromStatus = event.from();
        h.toStatus = event.to();
        h.actorUserId = event.actorUserId();
        h.at = event.at();
        h.memo = event.memo();
        h.kind = HistoryKind.TRANSITION;
        return h;
    }

    /** 상태가 바뀌지 않은 경고 행: from = to = 지금 상태. */
    public static ManifestHistory warning(Manifest manifest, Long actorUserId, String memo) {
        ManifestHistory h = new ManifestHistory();
        h.manifestId = manifest.getId();
        h.fromStatus = manifest.getStatus();
        h.toStatus = manifest.getStatus();
        h.actorUserId = actorUserId;
        h.at = Manifests.now();
        h.memo = memo;
        h.kind = HistoryKind.WARNING;
        return h;
    }
}

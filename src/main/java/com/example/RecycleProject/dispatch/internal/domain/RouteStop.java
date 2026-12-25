package com.example.RecycleProject.dispatch.internal.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 배차의 정지점(수거 지점). 인계서는 다른 모듈(manifest)이라 id 만 둔다. 순서 · eta 는 {@link Dispatch} 가 매긴다. */
@Entity
@Table(name = "route_stop")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RouteStop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "route_stop_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dispatch_id", nullable = false)
    private Dispatch dispatch;

    @Column(nullable = false)
    private int seq;

    @Column(name = "manifest_id", nullable = false)
    private Long manifestId;

    @Column(nullable = false)
    private LocalDateTime eta;

    static RouteStop of(Dispatch dispatch, Long manifestId) {
        RouteStop s = new RouteStop();
        s.dispatch = dispatch;
        s.manifestId = manifestId;
        return s;
    }

    void place(int seq, LocalDateTime eta) {
        this.seq = seq;
        this.eta = eta;
    }
}

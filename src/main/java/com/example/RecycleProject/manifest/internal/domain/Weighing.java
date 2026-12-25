package com.example.RecycleProject.manifest.internal.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 계근 기록. 인계서당 1건(manifest_id UNIQUE). net = gross - tare 는 서버가 계산한다.
 * message_id 는 MQTT 메시지 중복 방지용(2차), 수기 계근은 null.
 */
@Entity
@Table(name = "weighing")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Weighing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "weighing_id")
    private Long id;

    @Column(name = "manifest_id", nullable = false, updatable = false)
    private Long manifestId;

    @Column(name = "gross_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal grossKg;

    @Column(name = "tare_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal tareKg;

    @Column(name = "net_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal netKg;

    @Column(name = "weighed_at", nullable = false)
    private LocalDateTime weighedAt;

    @Column(name = "processor_id", nullable = false)
    private Long processorId;

    @Column(name = "scale_id")
    private Long scaleId;

    @Column(name = "message_id", length = 64)
    private String messageId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private WeighingSource source;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        this.createdAt = Manifests.now();
    }

    /** 수기 계근. gross/tare 는 이미 검증된 값(0 이상, tare ≤ gross, 소수 1자리)이어야 한다. */
    public static Weighing manual(Manifest manifest, BigDecimal grossKg, BigDecimal tareKg, LocalDateTime weighedAt) {
        if (tareKg.compareTo(grossKg) > 0) {
            throw Manifests.invalid("tareKg 는 grossKg 보다 클 수 없습니다.");
        }
        Weighing w = new Weighing();
        w.manifestId = manifest.getId();
        w.processorId = manifest.getProcessorId();
        w.grossKg = grossKg;
        w.tareKg = tareKg;
        w.netKg = grossKg.subtract(tareKg);
        w.weighedAt = weighedAt;
        w.source = WeighingSource.MANUAL;
        return w;
    }
}

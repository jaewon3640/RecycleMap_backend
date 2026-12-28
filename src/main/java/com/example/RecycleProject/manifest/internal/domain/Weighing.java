package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.manifest.ScaleWeighing;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 계근 기록. 인계서당 1건(manifest_id UNIQUE). 무게 계산은 서버가 한다.
 * gross · tare 는 트럭 값, truckNet = gross - tare, net = 이 인계서 몫. SINGLE 이면 net = truckNet, PROPORTIONAL 이면 다르다.
 * message_id 는 MQTT 메시지 번호, 수기 계근은 null.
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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Allocation allocation;

    @Column(name = "truck_net_kg", precision = 10, scale = 1)
    private BigDecimal truckNetKg;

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
        w.truckNetKg = w.netKg;
        w.allocation = Allocation.SINGLE;
        w.weighedAt = weighedAt;
        w.source = WeighingSource.MANUAL;
        return w;
    }

    /** 계근기(MQTT) 계근. netKg 는 이 인계서 몫 ({@link Allocation#split}). */
    public static Weighing scale(Manifest manifest, ScaleWeighing scale, Allocation allocation, BigDecimal netKg) {
        Weighing w = new Weighing();
        w.manifestId = manifest.getId();
        w.processorId = manifest.getProcessorId();
        w.scaleId = scale.scaleId();
        w.messageId = scale.messageId();
        w.grossKg = scale.grossKg();
        w.tareKg = scale.tareKg();
        w.truckNetKg = scale.grossKg().subtract(scale.tareKg());
        w.netKg = netKg;
        w.allocation = allocation;
        w.weighedAt = scale.weighedAt();
        w.source = WeighingSource.MQTT;
        return w;
    }
}

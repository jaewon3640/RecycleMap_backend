package com.example.RecycleProject.scale.internal.service;

import com.example.RecycleProject.auth.UserQueryPort;
import com.example.RecycleProject.dispatch.VehicleDispatchPort;
import com.example.RecycleProject.dispatch.VehicleDispatchPort.VehicleRef;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ManifestWeighingPort;
import com.example.RecycleProject.manifest.ScaleWeighing;
import com.example.RecycleProject.manifest.WeighableManifest;
import com.example.RecycleProject.scale.internal.domain.PendingReason;
import com.example.RecycleProject.scale.internal.domain.Reading;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import com.example.RecycleProject.scale.internal.repository.MqttMessageRepository;
import com.example.RecycleProject.scale.internal.repository.PendingReadingRepository;
import com.example.RecycleProject.scale.internal.repository.ReadingLogRepository;
import com.example.RecycleProject.scale.internal.repository.ScaleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 계근 메시지 하나 = 트랜잭션 하나. 메시지 번호 · 계근 · 전이 · 이력 · 수신 기록이 함께 커밋되거나 함께 롤백된다.
 * 롤백되면 메시지 번호도 사라지므로 같은 메시지를 다시 처리할 수 있다 (재시도는 {@link ReadingReceiver}).
 */
@Service
@RequiredArgsConstructor
class ReadingProcessor {

    /** RECEIVED 이상. 늦은 계근 판단에 쓴다 (§5b-3). */
    private static final Set<ManifestStatus> ARRIVED =
            EnumSet.of(ManifestStatus.RECEIVED, ManifestStatus.PROCESSED, ManifestStatus.REJECTED);

    private record Outcome(ReadingResult result, List<Long> manifestIds, Long pendingId) {
    }

    private final MqttMessageRepository messageRepository;
    private final ReadingLogRepository logRepository;
    private final PendingReadingRepository pendingRepository;
    private final ScaleRepository scaleRepository;
    private final VehicleDispatchPort dispatchPort;
    private final ManifestWeighingPort manifestPort;
    private final UserQueryPort userPort;

    @Transactional
    public ReadingResult process(Reading r) {
        if (!messageRepository.insertIfNew(r.messageId(), r.receivedAt())) {
            logRepository.insert(r, ReadingResult.DUPLICATE_IGNORED, List.of(), pendingRepository.findIdByMessage(r.messageId()));
            return ReadingResult.DUPLICATE_IGNORED;
        }
        Outcome outcome = decide(r);
        messageRepository.saveResult(r.messageId(), outcome.result());
        logRepository.insert(r, outcome.result(), outcome.manifestIds(), outcome.pendingId());
        return outcome.result();
    }

    private Outcome decide(Reading r) {
        if (!r.valid()) return pending(r, PendingReason.INVALID_PAYLOAD);
        if (!r.scaleId().equals(r.topicScaleId()) || !scaleRepository.belongsTo(r.scaleId(), r.processorId())) {
            return pending(r, PendingReason.UNKNOWN_SCALE);
        }
        VehicleRef vehicle = dispatchPort.findVehicle(r.plate()).orElse(null);
        if (vehicle == null) return pending(r, PendingReason.NO_CANDIDATE);

        // 계근한 날(KST)의 CONFIRMED 배차에 실린, 이 처리 회사로 가는 인계서 (취소된 것 제외), 정지점 순
        List<Long> stops = dispatchPort.confirmedManifestIds(vehicle.id(), r.measuredAt().toLocalDate());
        Map<Long, WeighableManifest> manifests = manifestPort.findManifests(stops);
        List<WeighableManifest> loaded = stops.stream().map(manifests::get)
                .filter(m -> m.processorId() == r.processorId() && m.status() != ManifestStatus.CANCELLED)
                .toList();

        List<Long> inTransit = loaded.stream().filter(m -> m.status() == ManifestStatus.IN_TRANSIT).map(WeighableManifest::id).toList();
        if (!inTransit.isEmpty()) {
            manifestPort.receive(new ScaleWeighing(r.messageId(), r.processorId(), r.scaleId(), r.grossKg(), r.tareKg(), r.measuredAt()),
                    inTransit, userPort.scaleSystemUserId(), "MQTT 계근 scale #" + r.scaleId());
            return new Outcome(ReadingResult.MATCHED, inTransit, null);
        }
        if (!loaded.isEmpty()) {
            if (!loaded.stream().allMatch(m -> ARRIVED.contains(m.status()))) return pending(r, PendingReason.NO_CANDIDATE); // 아직 인수 전
            List<Long> late = loaded.stream().map(WeighableManifest::id).toList();
            manifestPort.warn(late, userPort.scaleSystemUserId(), "늦게 온 계근 무시: messageId " + r.messageId());
            return new Outcome(ReadingResult.LATE_IGNORED, late, null);
        }
        return pending(r, undispatched(r, vehicle) >= 2 ? PendingReason.MULTIPLE_CANDIDATES : PendingReason.NO_CANDIDATE);
    }

    /** 같은 운반 회사가 배차 없이 싣고 오는 건수. 1건이어도 이 트럭 것이라는 근거가 없어 자동으로 붙이지 않는다 (§5c-4). */
    private long undispatched(Reading r, VehicleRef vehicle) {
        List<Long> ids = manifestPort.findInTransit(r.processorId(), vehicle.transporterId());
        Set<Long> dispatched = dispatchPort.dispatchedAmong(ids);
        return ids.stream().filter(id -> !dispatched.contains(id)).count();
    }

    private Outcome pending(Reading r, PendingReason reason) {
        return new Outcome(ReadingResult.PENDING, List.of(), pendingRepository.insert(r, reason));
    }
}

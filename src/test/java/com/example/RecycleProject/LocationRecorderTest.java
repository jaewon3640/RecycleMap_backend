package com.example.RecycleProject;

import com.example.RecycleProject.tracking.internal.consumer.LocationConsumer;
import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.domain.Position;
import com.example.RecycleProject.tracking.internal.repository.PositionStore;
import com.example.RecycleProject.tracking.internal.service.LocationRecorder;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.listener.BatchListenerFailedException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 위치 소비: 중복 · 순서 역전 · 배차 연결 (docs/w7-api-contract.md §1, §2-2, §3) */
class LocationRecorderTest extends TrackingTestBase {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired LocationRecorder recorder;
    @Autowired LocationConsumer consumer;
    @Autowired PositionStore positions;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Test
    @DisplayName("같은 묶음을 두 번 처리해도 한 행씩이고, 먼저 들어온 값이 남는다")
    void duplicates() {
        List<LocationPoint> batch = List.of(point(0, 37.5), point(5, 37.4), point(10, 37.3));
        recorder.record(batch);
        recorder.record(batch);
        recorder.record(List.of(point(5, 50.0)));
        assertThat(jdbc.queryForList("SELECT lat FROM vehicle_location WHERE vehicle_id = ? ORDER BY recorded_at", Double.class, f.vehicle))
                .containsExactly(37.3, 37.4, 37.5);
    }

    @Test
    @DisplayName("순서가 섞여 여러 묶음으로 와도 Redis 는 가장 새 recordedAt 을 갖는다")
    void outOfOrder() {
        List<LocationPoint> all = new ArrayList<>();
        for (int i = 0; i < 60; i++) all.add(point(i * 5, 30 + i * 0.1));
        Collections.shuffle(all, new Random(3));
        for (int from = 0; from < 60; from += 7) recorder.record(all.subList(from, Math.min(60, from + 7)));

        Position latest = positions.find(List.of(f.vehicle)).get(f.vehicle);
        assertThat(latest.recordedAt()).isEqualTo(now);
        assertThat(latest.lat()).isEqualTo(30.0);
        assertThat(f.count("vehicle_location", "vehicle_id = ?", f.vehicle)).isEqualTo(60);
        assertThat(positions.updateIfNewer(List.of(new Position(f.vehicle, 1, 1, null, null, now, null)))).as("같은 시각은 바꾸지 않는다").isZero();
        assertThat(positions.updateIfNewer(List.of(new Position(f.vehicle, 1, 1, null, null, now.plusMillis(1), null)))).isEqualTo(1);
        assertThat(positions.find(List.of(f.vehicle)).get(f.vehicle).speedKmh()).as("앞 위치의 속도가 남지 않는다").isNull();
    }

    @Test
    @DisplayName("점을 찍은 날(서울)의 CONFIRMED 배차만 붙인다. PLANNED 이거나 다른 날이면 null")
    void dispatchOfTheDay() {
        LocalDate today = LocalDate.now(SEOUL);
        long planned = f.vehicle("P" + f.tag);
        cleanKey("vehicle:pos:" + planned);
        long dispatch = f.dispatch(f.vehicle, today, "CONFIRMED");
        f.dispatch(planned, today, "PLANNED");
        Instant midnight = today.atStartOfDay(SEOUL).toInstant();
        recorder.record(List.of(at(f.vehicle, midnight, 1), at(f.vehicle, midnight.minusMillis(1), 1), at(planned, midnight, 1)));

        assertThat(jdbc.queryForList("SELECT dispatch_id FROM vehicle_location WHERE vehicle_id = ? ORDER BY recorded_at", Long.class, f.vehicle))
                .containsExactly(null, dispatch);
        assertThat(jdbc.queryForObject("SELECT dispatch_id FROM vehicle_location WHERE vehicle_id = ?", Long.class, planned)).isNull();
    }

    @Test
    @DisplayName("깨진 메시지: 앞의 정상 점은 저장하고, 깨진 레코드를 짚어 예외를 던진다 (그것만 DLT 로 간다)")
    void unreadableMessage() throws Exception {
        List<ConsumerRecord<String, String>> records = List.of(record(0, objectMapper.writeValueAsString(point(5, 37.5))),
                record(1, "{깨짐"), record(2, objectMapper.writeValueAsString(point(0, 37.6))));
        assertThatThrownBy(() -> consumer.consume(records)).isInstanceOfSatisfying(BatchListenerFailedException.class,
                e -> assertThat(e.getRecord().offset()).isEqualTo(1));
        assertThat(f.count("vehicle_location", "vehicle_id = ?", f.vehicle)).isEqualTo(1);
        consumer.consume(records.subList(2, 3)); // 컨테이너가 다음 레코드부터 이어 준다
        assertThat(f.count("vehicle_location", "vehicle_id = ?", f.vehicle)).isEqualTo(2);
    }

    private static ConsumerRecord<String, String> record(long offset, String value) {
        return new ConsumerRecord<>("vehicle.location", 0, offset, "1", value);
    }

    private LocationPoint point(int secondsAgo, double lat) {
        return at(f.vehicle, now.minusSeconds(secondsAgo), lat);
    }

    private LocationPoint at(long vehicleId, Instant at, double lat) {
        return new LocationPoint(vehicleId, at, lat, 127.0, 10.0, null, now);
    }
}

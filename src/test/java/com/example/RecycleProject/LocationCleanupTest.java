package com.example.RecycleProject;

import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.repository.LocationPartitions;
import com.example.RecycleProject.tracking.internal.repository.LocationPartitions.Partition;
import com.example.RecycleProject.tracking.internal.repository.LocationRepository;
import com.example.RecycleProject.tracking.internal.service.LocationCleanupService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 정리 잡 (docs/w7-api-contract.md §3). DDL 은 롤백되지 않으므로 트랜잭션 없이 돌고, 만든 행을 직접 지운다. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LocationCleanupTest extends TrackingTestBase {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final long A = 9_000_000_001L, B = 9_000_000_002L;

    @Autowired LocationCleanupService cleanup;
    @Autowired LocationPartitions partitions;
    @Autowired LocationRepository locations;

    private final LocalDate today = LocalDate.now(SEOUL);

    /** 어제까지 앱이 매일 돈 것처럼: 10일 전 ~ 내일까지 하루짜리 파티션 */
    @BeforeEach
    void layout() {
        deleteRows();
        repartition(today.minusDays(10), today.plusDays(1));
        for (int daysAgo : List.of(9, 8, 7, 0)) {
            insert(A, today.minusDays(daysAgo), 13);
            insert(B, today.minusDays(daysAgo), 1);
        }
    }

    @AfterEach
    void restore() {
        deleteRows();
        repartition(today.minusDays(1), today.plusDays(LocationPartitions.DAYS_AHEAD));
        f.cleanUp();
    }

    @Test
    @DisplayName("8일 전부터 요약하고 파티션을 지운다. 7일 전 ~ 오늘 원본은 그대로, 앞으로 3일치 파티션이 생긴다")
    void summarizeThenDrop() {
        cleanup.run(today);

        assertThat(partitions.list()).extracting(Partition::until).containsExactlyElementsOf(
                today.minusDays(6).datesUntil(today.plusDays(LocationPartitions.DAYS_AHEAD + 2)).toList());
        assertThat(rows()).isEqualTo(2 * 14); // 7일 전 + 오늘
        assertThat(summaries()).extracting(r -> r.get("vehicle_id"), r -> r.get("date").toString(), r -> r.get("point_count")).containsExactly(
                org.assertj.core.groups.Tuple.tuple(A, today.minusDays(9).toString(), 13), org.assertj.core.groups.Tuple.tuple(A, today.minusDays(8).toString(), 13),
                org.assertj.core.groups.Tuple.tuple(B, today.minusDays(9).toString(), 1), org.assertj.core.groups.Tuple.tuple(B, today.minusDays(8).toString(), 1));
    }

    @Test
    @DisplayName("두 번 돌려도 파티션 · 원본 · 요약이 모두 같다")
    void runningTwiceIsTheSame() {
        cleanup.run(today);
        var partitionsAfter = partitions.list();
        var summariesAfter = summaries();
        int rowsAfter = rows();
        cleanup.run(today);
        assertThat(partitions.list()).isEqualTo(partitionsAfter);
        assertThat(summaries()).isEqualTo(summariesAfter);
        assertThat(rows()).isEqualTo(rowsAfter);
    }

    @Test
    @DisplayName("도중에 죽은 뒤: 이미 있는 요약은 건드리지 않고 나머지만 만든다")
    void resumes() {
        jdbc.update("""
                INSERT INTO route_summary (vehicle_id, date, point_count, distance_km, first_at, last_at, simplified_path)
                VALUES (?, ?, 777, 0, NOW(3), NOW(3), '[]')""", A, today.minusDays(9));
        cleanup.run(today);
        assertThat(summaries()).extracting(r -> r.get("point_count")).containsExactly(777, 13, 1, 1);
    }

    @Test
    @DisplayName("요약이 없는 행이 있으면 파티션을 지우지 않는다")
    void neverDropsWithoutSummary() {
        assertThatThrownBy(() -> partitions.dropBefore(today.minusDays(7))).hasMessageContaining("요약이 없는"); // Spring 이 @Repository 예외를 감싸므로 종류는 보지 않는다
        assertThat(rows()).isEqualTo(4 * 14);
    }

    @Test
    @DisplayName("잡이 며칠 못 돌아 파티션이 모자라도, 저장 직전에 만들어 점을 잃지 않는다")
    void ensureBeforeInsert() {
        partitions.create(today.plusDays(5));
        assertThat(partitions.list()).last().extracting(Partition::until).isEqualTo(today.plusDays(6));
        insert(A, today.plusDays(5), 3);
        assertThat(locations.findTrack(A, today.plusDays(5))).hasSize(3);
    }

    private void insert(long vehicleId, LocalDate day, int count) {
        List<LocationPoint> points = new ArrayList<>();
        Instant start = day.atTime(9, 0).atZone(SEOUL).toInstant();
        for (int i = 0; i < count; i++) points.add(new LocationPoint(vehicleId, start.plusSeconds(5L * i), 37.5 + i * 0.001, 127.0, 30.0, null, start));
        assertThat(locations.insertIgnore(points, p -> null)).isEqualTo(count); // 파티션이 없으면 오류 없이 0
    }

    private void repartition(LocalDate from, LocalDate to) {
        String parts = String.join(", ", from.datesUntil(to.plusDays(1))
                .map(d -> "PARTITION p" + d.toString().replace("-", "") + " VALUES LESS THAN (TO_DAYS('" + d.plusDays(1) + "'))").toList());
        jdbc.execute("ALTER TABLE vehicle_location PARTITION BY RANGE (TO_DAYS(recorded_at)) (" + parts + ")");
    }

    private int rows() {
        return f.count("vehicle_location", "vehicle_id IN (?, ?)", A, B);
    }

    private List<Map<String, Object>> summaries() {
        return jdbc.queryForList("SELECT * FROM route_summary WHERE vehicle_id IN (?, ?) ORDER BY vehicle_id, date", A, B);
    }

    private void deleteRows() {
        for (String table : List.of("vehicle_location", "route_summary")) jdbc.update("DELETE FROM " + table + " WHERE vehicle_id IN (?, ?)", A, B);
    }
}

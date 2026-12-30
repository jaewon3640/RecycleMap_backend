package com.example.RecycleProject.tracking.internal.repository;

import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.domain.TrackPoint;
import com.example.RecycleProject.tracking.internal.domain.Tracks;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/** 위치 이력 (vehicle_location). */
@Repository
@RequiredArgsConstructor
public class LocationRepository {

    public record VehicleDay(long vehicleId, LocalDate date) {
    }

    private final JdbcTemplate jdbc;

    /**
     * 여러 행을 INSERT 한 문장으로 넣는다. 이미 있는 (차량, 시각)은 건너뛰고, 실제로 들어간 행 수를 돌려준다.
     * 주의: IGNORE 는 맞는 파티션이 없는 행도 오류 없이 버린다 → 먼저 {@link LocationPartitions#ensureThrough} 를 부를 것.
     */
    public int insertIgnore(List<LocationPoint> points, Function<LocationPoint, Long> dispatchId) {
        List<Object> args = new ArrayList<>(points.size() * 8);
        for (LocationPoint p : points) {
            Collections.addAll(args, p.vehicleId(), Tracks.toLocal(p.recordedAt()), p.lat(), p.lng(), p.speedKmh(), p.heading(),
                    dispatchId.apply(p), Tracks.toLocal(p.receivedAt()));
        }
        return jdbc.update("""
                INSERT IGNORE INTO vehicle_location (vehicle_id, recorded_at, lat, lng, speed_kmh, heading, dispatch_id, received_at)
                VALUES """ + String.join(",", Collections.nCopies(points.size(), "(?,?,?,?,?,?,?,?)")), args.toArray());
    }

    /** 그날(서울)의 점, 시각 오름차순. 범위 조건이라 그날 파티션만 읽는다. */
    public List<TrackPoint> findTrack(long vehicleId, LocalDate date) {
        return jdbc.query("""
                SELECT recorded_at, lat, lng, speed_kmh FROM vehicle_location
                WHERE vehicle_id = ? AND recorded_at >= ? AND recorded_at < ? ORDER BY recorded_at""",
                (rs, n) -> new TrackPoint(Tracks.toInstant(rs.getObject(1, LocalDateTime.class)), rs.getDouble(2), rs.getDouble(3),
                        rs.getObject(4, Double.class)),
                vehicleId, date.atStartOfDay(), date.plusDays(1).atStartOfDay());
    }

    /** keepFrom 전의 원본이 있는데 요약이 아직 없는 (차량, 날). */
    public List<VehicleDay> findUnsummarizedBefore(LocalDate keepFrom) {
        return jdbc.query("""
                SELECT d.vehicle_id, d.day FROM (SELECT DISTINCT vehicle_id, DATE(recorded_at) AS day FROM vehicle_location WHERE recorded_at < ?) d
                LEFT JOIN route_summary s ON s.vehicle_id = d.vehicle_id AND s.date = d.day
                WHERE s.vehicle_id IS NULL ORDER BY d.day, d.vehicle_id""",
                (rs, n) -> new VehicleDay(rs.getLong(1), rs.getObject(2, LocalDate.class)), keepFrom.atStartOfDay());
    }
}

package com.example.RecycleProject.tracking.internal.repository;

import com.example.RecycleProject.tracking.internal.domain.RouteSummary;
import com.example.RecycleProject.tracking.internal.domain.TrackPoint;
import com.example.RecycleProject.tracking.internal.domain.Tracks;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 하루 경로 요약 (route_summary). simplified_path = [[epochMillis, lat, lng, speedKmh], ...] */
@Repository
@RequiredArgsConstructor
public class RouteSummaryRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /** 이미 있으면 그대로 둔다. */
    public void insertIfAbsent(RouteSummary s) {
        jdbc.update("""
                INSERT INTO route_summary (vehicle_id, date, point_count, distance_km, first_at, last_at, max_speed_kmh, simplified_path)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE vehicle_id = route_summary.vehicle_id""",
                s.vehicleId(), s.date(), s.pointCount(), BigDecimal.valueOf(s.distanceKm()).setScale(3, RoundingMode.HALF_UP),
                Tracks.toLocal(s.firstAt()), Tracks.toLocal(s.lastAt()), s.maxSpeedKmh(), write(s.simplifiedPath()));
    }

    public Optional<RouteSummary> find(long vehicleId, LocalDate date) {
        return jdbc.query("SELECT * FROM route_summary WHERE vehicle_id = ? AND date = ?",
                (rs, n) -> new RouteSummary(vehicleId, date, rs.getInt("point_count"), rs.getDouble("distance_km"),
                        Tracks.toInstant(rs.getObject("first_at", LocalDateTime.class)), Tracks.toInstant(rs.getObject("last_at", LocalDateTime.class)),
                        rs.getObject("max_speed_kmh", Double.class), read(rs.getString("simplified_path"))),
                vehicleId, date).stream().findFirst();
    }

    private String write(List<TrackPoint> path) {
        List<Object[]> rows = path.stream()
                .map(p -> new Object[]{p.recordedAt().toEpochMilli(), round6(p.lat()), round6(p.lng()), p.speedKmh()}).toList();
        try {
            return objectMapper.writeValueAsString(rows);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<TrackPoint> read(String json) {
        try {
            List<TrackPoint> path = new ArrayList<>();
            for (JsonNode p : objectMapper.readTree(json)) {
                path.add(new TrackPoint(Instant.ofEpochMilli(p.get(0).asLong()), p.get(1).asDouble(), p.get(2).asDouble(),
                        p.get(3).isNull() ? null : p.get(3).asDouble()));
            }
            return path;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("simplified_path 를 읽을 수 없습니다", e);
        }
    }

    /** 소수 6자리 ≈ 11cm. GPS 오차보다 훨씬 작다. */
    private static double round6(double value) {
        return Math.round(value * 1e6) / 1e6;
    }
}

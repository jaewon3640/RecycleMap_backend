package com.example.RecycleProject.tracking.internal.repository;

import com.example.RecycleProject.tracking.internal.domain.Tracks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Statement;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * vehicle_location 의 하루짜리 파티션 관리.
 * NOT_SUPPORTED: ALTER TABLE 은 트랜잭션을 멋대로 커밋한다. 또 부른 쪽 트랜잭션이 이 표를 읽었다면 그 메타데이터 잠금을 ALTER 가 끝없이 기다린다.
 * 그래서 부른 쪽 트랜잭션을 잠시 멈추고 다른 커넥션에서 실행한다.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class LocationPartitions {

    /** 앞으로 며칠치를 미리 만드나 (계약 §3) */
    public static final int DAYS_AHEAD = 3;

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("'p'yyyyMMdd");
    private static final long TO_DAYS_EPOCH = 719_528; // MySQL TO_DAYS('1970-01-01')

    /** until 전날까지의 행이 든다 (아래 경계는 앞 파티션의 until) */
    public record Partition(String name, LocalDate until) {
    }

    private final JdbcTemplate jdbc;
    private volatile LocalDate readyUntil = LocalDate.MIN;

    /** day 의 행을 넣을 파티션이 있게 한다. 보통은 정리 잡이 만들어 두었으므로 메모리의 값만 비교하고 끝난다. */
    public void ensureThrough(LocalDate day) {
        if (day.isBefore(readyUntil)) return;
        LocalDate ahead = Tracks.today().plusDays(DAYS_AHEAD);
        create(day.isAfter(ahead) ? day : ahead);
    }

    /** lastDay 까지 하루 하나씩 만든다. 이미 있으면 아무것도 하지 않는다. */
    public void create(LocalDate lastDay) {
        LocalDate until = lastUntil();
        if (!until.isAfter(lastDay)) {
            // 앱이 오래 꺼져 있었으면 비어 있는 옛날까지 만들지 않고 어제부터 만든다 (첫 파티션이 그 사이를 다 덮는다)
            LocalDate yesterday = Tracks.today().minusDays(1);
            LocalDate day = until.isBefore(yesterday) && !yesterday.isAfter(lastDay) ? yesterday : until;
            List<String> parts = new ArrayList<>();
            for (; !day.isAfter(lastDay); day = day.plusDays(1)) {
                parts.add("PARTITION " + NAME.format(day) + " VALUES LESS THAN (TO_DAYS('" + day.plusDays(1) + "'))");
            }
            try {
                ddl("ALTER TABLE vehicle_location ADD PARTITION (" + String.join(", ", parts) + ")");
                log.info("[Tracking] 파티션 추가: {} ~ {}", until, lastDay);
            } catch (DataAccessException e) {
                if (!lastUntil().isAfter(lastDay)) throw e; // 다른 소비자 · 인스턴스가 먼저 만들었으면 괜찮다
            }
        }
        readyUntil = lastDay.plusDays(1);
    }

    /** keepFrom 전 날짜만 든 파티션을 지우고 이름을 돌려준다. 요약이 없는 행이 하나라도 있으면 지우지 않고 실패한다. */
    public List<String> dropBefore(LocalDate keepFrom) {
        List<String> old = list().stream().filter(p -> !p.until().isAfter(keepFrom)).map(Partition::name).toList();
        for (String name : old) {
            Integer missing = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM (SELECT DISTINCT vehicle_id, DATE(recorded_at) AS day FROM vehicle_location PARTITION (%s)) d
                    LEFT JOIN route_summary s ON s.vehicle_id = d.vehicle_id AND s.date = d.day WHERE s.vehicle_id IS NULL""".formatted(name), Integer.class);
            if (missing != 0) throw new IllegalStateException("요약이 없는 경로가 " + missing + "건 있어 파티션을 지우지 않습니다: " + name);
            try {
                ddl("ALTER TABLE vehicle_location DROP PARTITION " + name);
            } catch (DataAccessException e) {
                if (list().stream().anyMatch(p -> p.name().equals(name))) throw e; // 다른 인스턴스가 먼저 지웠으면 괜찮다
            }
        }
        return old;
    }

    /** 오래된 순 */
    public List<Partition> list() {
        return jdbc.query("""
                SELECT PARTITION_NAME, PARTITION_DESCRIPTION FROM information_schema.PARTITIONS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vehicle_location' ORDER BY PARTITION_ORDINAL_POSITION""",
                (rs, n) -> new Partition(rs.getString(1), LocalDate.ofEpochDay(rs.getLong(2) - TO_DAYS_EPOCH)));
    }

    private LocalDate lastUntil() {
        List<Partition> all = list();
        return all.get(all.size() - 1).until();
    }

    /** 표를 오래 읽는 쿼리가 있으면 DDL 이 기다리고, 그 뒤의 모든 쿼리가 다시 DDL 을 기다린다. 기본값(1년) 대신 10초에 포기한다. */
    private void ddl(String sql) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET SESSION lock_wait_timeout = 10");
                try {
                    statement.execute(sql);
                } finally {
                    statement.execute("SET SESSION lock_wait_timeout = DEFAULT");
                }
            }
            return null;
        });
    }
}

package com.example.RecycleProject.experiment.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * W7 위치추적 실험 (docs/w7-tracking-experiments.md, 계약 §6). 실제 앱 프로세스 + 실제 Kafka + 파이썬 GPS 시뮬레이터.
 * 실행: docker compose up -d kafka → ./gradlew trackingExperiment. 전용 스키마 recycle_exp_w7, Redis DB 5, 토픽 접두사 exp-… 만 쓴다.
 */
@Tag("tracking-experiment")
class TrackingExperimentTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Path OUT = Path.of("build/tracking");
    private static final String DB_URL = System.getenv("SPRING_DATASOURCE_URL");
    private static final String DB_USER = System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", "root");
    private static final String DB_PASSWORD = System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", "1234");
    private static final String PREFIX = "exp-" + System.currentTimeMillis() + ".";
    private static final String KAFKA = "localhost:9092";
    private static final int PORT = 18098, REDIS_DB = 5, VEHICLES = 100;
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static JdbcTemplate jdbc;
    private static LettuceConnectionFactory redisConnection;
    private static StringRedisTemplate redis;
    private static AdminClient admin;
    private Process app;

    @BeforeAll
    static void setUp() throws Exception {
        Files.createDirectories(OUT);
        redisConnection = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 6379));
        redisConnection.setDatabase(REDIS_DB);
        redisConnection.afterPropertiesSet();
        redis = new StringRedisTemplate(redisConnection);
        admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA, "default.api.timeout.ms", 3000, "request.timeout.ms", 2000));
        jdbc = new JdbcTemplate(new DriverManagerDataSource(DB_URL, DB_USER, DB_PASSWORD));
        startApp().destroyForcibly().waitFor(); // 스키마와 시드는 앱(Flyway)이 만든다
        fleet();
    }

    @AfterEach
    void stopApp() throws Exception {
        if (app != null) app.destroyForcibly().waitFor();
        jdbc.execute("TRUNCATE TABLE vehicle_location");
        jdbc.execute("TRUNCATE TABLE outbox");
        redis.delete(redis.keys("*")); // 실험 전용 DB 번호
    }

    @AfterAll
    static void tearDown() throws Exception {
        admin.deleteTopics(admin.listTopics().names().get().stream().filter(t -> t.startsWith(PREFIX)).toList()).all().get();
        admin.close();
        redisConnection.destroy();
    }

    // ───────────────────────── 1 · 3. 수집 ─────────────────────────

    @Test
    @DisplayName("1. 차량 10 · 50 · 100대 × 5초: 수집 p95 · lag · DB 쓰기 TPS · Redis 반영 지연")
    void ingest() throws Exception {
        StringBuilder table = new StringBuilder("| 차량 | 요청 | 수집 API p50 / p95 / p99 ms | lag 최대 / p95 (건) | DB 쓰기 행/초 | 받은 뒤 Redis 반영 p50 / p95 ms |\n|---|---|---|---|---|---|\n");
        for (int vehicles : List.of(10, 50, 100)) {
            app = startApp();
            Run run = simulate("ingest-" + vehicles, "--vehicles", "" + vehicles, "--interval", "5", "--duration", "60");
            table.append("| %d | %d | %s / %s / %s | %d / %d | %.1f | %s |\n".formatted(vehicles, run.requests(), run.ms("p50"), run.ms("p95"), run.ms("p99"),
                    run.maxLag(), run.p95Lag(), run.accepted() / 60.0, delay()));
            assertSaved(run);
            stopApp();
        }
        write("1-ingest.md", table);
    }

    @Test
    @DisplayName("3. Kafka 경유 vs 앱이 바로 저장: 같은 부하에서 p95 · TPS · 요청 스레드 점유")
    void kafkaOrDirect() throws Exception {
        StringBuilder table = new StringBuilder("| 부하 | 회차 | 방식 | 요청/초 | 점/초 | p50 / p95 / p99 ms | 503 | 평균 점유 요청 스레드 | lag 최대 |\n|---|---|---|---|---|---|---|---|---|\n");
        String[][] loads = {{"100대 × 1점", "--interval", "0.5", "--batch", "1"}, {"100대 × 20점", "--interval", "0.05", "--batch", "20"}};
        for (String[] load : loads) {
            int turn = 0;
            for (boolean direct : List.of(false, true, true, false)) { // 먼저 도는 쪽이 유리하거나 불리하지 않게 순서를 뒤집어 한 번 더
                turn++;
                app = direct ? startApp("--experiment.direct-insert=true") : startApp();
                simulate("warm", "--vehicles", "100", "--interval", load[2], "--batch", load[4], "--duration", "5"); // JIT · 커넥션 준비
                double before = metric("http_server_requests_seconds_sum", "uri=\"/api/tracking/batch\"");
                Run run = simulate((direct ? "direct-" : "kafka-") + load[4], "--vehicles", "100", "--interval", load[2], "--batch", load[4], "--duration", "25");
                double busy = (metric("http_server_requests_seconds_sum", "uri=\"/api/tracking/batch\"") - before) / 25;
                table.append("| %s | %d | %s | %.0f | %.0f | %s / %s / %s | %d | %.2f | %s |\n".formatted(load[0], (turn + 1) / 2, direct ? "바로 저장" : "Kafka", run.requests() / 25.0, run.accepted() / 25.0,
                        run.ms("p50"), run.ms("p95"), run.ms("p99"), run.json().get("status").path("503").asInt(), busy, direct ? "-" : run.maxLag()));
                assertSaved(run);
                stopApp();
            }
        }
        write("3-kafka-or-direct.md", table);
    }

    // ───────────────────────── 4 · 5. 문제 주입 ─────────────────────────

    @Test
    @DisplayName("4. 중복 10% · 순서 역전 10% · 지연 5%: DB 중복 0, Redis 는 최신값")
    void faults() throws Exception {
        app = startApp();
        Run run = simulate("faults", "--vehicles", "100", "--interval", "1", "--batch", "3", "--duplicate", "0.1", "--reorder", "0.1", "--delay", "0.05",
                "--delay-seconds", "8", "--duration", "40");
        assertSaved(run);
        Map<Long, Long> newest = new HashMap<>();
        for (Point p : run.points()) newest.merge(p.vehicleId(), p.at(), Math::max);
        long stale = newest.entrySet().stream().filter(e -> !String.valueOf(e.getValue()).equals(redis.opsForHash().get("vehicle:pos:" + e.getKey(), "recordedAt"))).count();
        int rows = rows();
        int outOfOrder = 0; // 그 차량의 더 새로운 점보다 늦게 받은 점
        Map<Long, Long> seen = new HashMap<>();
        for (Point p : run.points()) if (seen.merge(p.vehicleId(), p.at(), Math::max) > p.at()) outOfOrder++;
        write("4-faults.md", """
                | 항목 | 값 |
                |---|---|
                | 받아들인 점 (중복 포함) | %d |
                | 주입한 중복 | %d |
                | 순서가 뒤집혀 도착한 점 | %d |
                | 서로 다른 (차량, 시각) | %d |
                | DB 행 | %d |
                | 소비자가 버린 중복 (tracking.location.duplicated) | %.0f |
                | Redis 가 최신이 아닌 차량 | **%d** / 100 |
                """.formatted(run.points().size(), run.json().get("injectedDuplicates").asInt(), outOfOrder, new HashSet<>(run.points()).size(), rows,
                metric("tracking_location_duplicated_total", ""), stale));
        assertThat(stale).isZero();
        assertThat(rows).isEqualTo(new HashSet<>(run.points()).size());
    }

    @Test
    @DisplayName("5-1. 브로커 30초 중단: 503 비율, 복구 뒤 lag 해소 시간, 유실 0")
    void brokerOutage() throws Exception {
        app = startApp();
        Run run = simulate("outage", "--vehicles", "100", "--interval", "1", "--batch", "5", "--duration", "75", "--broker-outage", "12:30");
        double stopped = run.json().get("outage").get(0).asDouble(), started = run.json().get("outage").get(1).asDouble();
        List<Request> requests = run.log();
        List<Request> during = requests.stream().filter(r -> r.at() >= stopped + 0.5 && r.at() <= started).toList();
        long failed = during.stream().filter(r -> r.status() == 503).count();
        double firstOk = requests.stream().filter(r -> r.at() > started && r.status() == 202).mapToDouble(Request::at).min().orElseThrow();
        double lastFail = requests.stream().filter(r -> r.status() != 202).mapToDouble(Request::at).max().orElseThrow();
        List<Double> failMs = during.stream().filter(r -> r.status() == 503).map(Request::ms).sorted().toList();
        long usual = run.lag().stream().filter(l -> l.at() < stopped).mapToLong(Lag::lag).max().orElse(0); // 부하가 계속되므로 0 이 아니라 평소 최대치로 돌아온 때를 잰다
        Lag peak = run.lag().stream().filter(l -> l.at() > started).max(java.util.Comparator.comparingLong(Lag::lag)).orElseThrow();
        double drained = run.lag().stream().filter(l -> l.at() >= peak.at() && l.lag() <= usual).mapToDouble(Lag::at).min().orElseThrow();
        assertSaved(run);
        write("5-1-outage.md", """
                | 항목 | 값 |
                |---|---|
                | 중단 구간 요청 / 503 | %d / %d (%.0f%%) |
                | 전체 요청 중 503 | %.1f%% |
                | 503 을 받기까지 p50 / 최대 ms | %.0f / %.0f |
                | 브로커 시작 명령이 끝난 뒤 첫 202 까지 | %.1f초 |
                | 〃 마지막 실패까지 | %.1f초 |
                | 〃 lag 이 중단 전 최대치(%d건) 이하로 돌아올 때까지 | %.1f초 (최대 lag %d건, 최대에서 %.1f초) |
                | 받아들인 점 / DB 행 / 유실 | %d / %d / **%d** |
                | 끝내 못 보낸 점 | %d |
                """.formatted(during.size(), failed, 100.0 * failed / during.size(), 100.0 * requests.stream().filter(r -> r.status() == 503).count() / requests.size(),
                failMs.get(failMs.size() / 2), failMs.get(failMs.size() - 1), firstOk - started, lastFail - started, usual, drained - started, peak.lag(), drained - peak.at(),
                new HashSet<>(run.points()).size(), rows(), missing(run), run.json().get("unsentPoints").asInt()));
    }

    @Test
    @DisplayName("5-2. 전송 중 앱(소비자) 강제 종료 → 10초 뒤 재시작: 받아들인 점 유실 0")
    void consumerRestart() throws Exception {
        app = startApp();
        long[] backlog = {0};
        double[] killed = {0};
        Run run = simulate("restart", () -> {
            Thread.sleep(15_000);
            app.destroyForcibly().waitFor();
            killed[0] = System.currentTimeMillis() / 1000.0;
            backlog[0] = lag();
            Thread.sleep(10_000);
            app = startApp("--logging.level.org.apache.kafka.clients.consumer=info", "--logging.level.org.springframework.kafka=info");
            return null;
        }, "--vehicles", "100", "--interval", "0.2", "--batch", "5", "--duration", "50");
        assertSaved(run);
        double back = run.log().stream().filter(r -> r.at() > killed[0] && r.status() == 202).mapToDouble(Request::at).min().orElseThrow();
        long messages = ends("vehicle.location").values().stream().mapToLong(Long::longValue).sum();
        int distinct = new HashSet<>(run.points()).size();
        write("5-2-restart.md", """
                | 항목 | 값 |
                |---|---|
                | 강제 종료 순간 커밋되지 않은 메시지 (lag) | %d |
                | 앱이 없던 시간 (종료 → 첫 202) | %.1f초 |
                | 실패한 요청 (앱이 없던 동안) | %d / %d |
                | 토픽 메시지 / 서로 다른 점 | %d / %d (단말이 다시 보낸 중복 %d) |
                | 받아들인 점 / DB 행 / 유실 | %d / %d / **%d** |
                | 재시작한 앱이 버린 중복 | %.0f |
                """.formatted(backlog[0], back - killed[0], run.requests() - run.json().get("status").path("202").asInt(), run.requests(),
                messages, distinct, messages - distinct, new HashSet<>(run.points()).size(), rows(), missing(run),
                metric("tracking_location_duplicated_total", "")));
    }

    // ───────────────────────── 6. outbox ─────────────────────────

    @Test
    @DisplayName("6. outbox: 전이 1,000건 발행 누락 0 · 지연 p95, 릴레이 강제 종료 뒤 중복은 소비자가 무시")
    void outbox() throws Exception {
        app = startApp();
        StringBuilder table = new StringBuilder("| 전이 1,000건 | 걸린 시간 | outbox 행 / 미발행 | Redis 반영 | 발행 지연 p50 / p95 / 최대 ms |\n|---|---|---|---|---|\n");
        for (int perSecond : List.of(50, 0)) {
            List<Long> ids = manifests(1000);
            double seconds = cancelAll(ids, perSecond);
            await(Duration.ofSeconds(40), () -> unpublished() == 0 && reflected(ids) == 1000);
            table.append("| %s | %.1f초 | %d / %d | %d | %s |\n".formatted(perSecond == 0 ? "한꺼번에 (동시 8)" : "초당 " + perSecond + "건", seconds,
                    count("SELECT COUNT(*) FROM outbox"), unpublished(), reflected(ids), publishDelay()));
            assertThat(count("SELECT COUNT(DISTINCT aggregate_id) FROM outbox")).isEqualTo(1000);
            jdbc.execute("TRUNCATE TABLE outbox"); // 번호가 1부터 다시 시작하므로 이미 반영된 상태도 지운다
            redis.delete(redis.keys("manifest:status:*"));
        }

        // 강제 종료: 전이가 몰리는 동안 죽인다. 게다가 "발행은 했는데 기록 전에 죽은" 순간을 반드시 만들려고, 이미 발행된 100건의 기록을 지운다
        List<Long> ids = manifests(1000);
        long before = messages();
        cancelAll(ids, 0);
        Thread.sleep(2_000);
        app.destroyForcibly().waitFor();
        int left = unpublished();
        jdbc.update("UPDATE outbox SET published_at = NULL WHERE published_at IS NOT NULL ORDER BY id DESC LIMIT 100");
        app = startApp();
        await(Duration.ofSeconds(40), () -> unpublished() == 0 && reflected(ids) == 1000 && lag("tracking-control", "manifest.events") == 0);
        long sent = messages() - before;
        int distinct = distinctOutboxIds(ids);
        table.append("""

                | 릴레이 강제 종료 | 값 |
                |---|---|
                | 죽은 순간 발행 안 된 행 | %d |
                | 재시작 뒤 발행 안 된 행 | %d |
                | 토픽에 들어간 메시지 / 서로 다른 outboxId | %d / %d (중복 %d) |
                | 상태가 최신인 인계서 (Redis = DB) | %d / 1000 |
                """.formatted(left, unpublished(), sent, distinct, sent - distinct, reflected(ids)));
        write("6-outbox.md", table);
        assertThat(distinct).isEqualTo(1000);
        assertThat(sent).isGreaterThanOrEqualTo(1100);
    }

    // ───────────────────────── 2 · 7. 디스크 · 정리 잡 ─────────────────────────

    @Test
    @DisplayName("2 · 7. 100대 하루치(5초 간격 24시간) 디스크, 요약 압축률, 정리 잡 2회, DROP vs DELETE")
    void diskAndCleanup() throws Exception {
        LocalDate today = LocalDate.now(SEOUL), oldDay = today.minusDays(9), deleteDay = today.minusDays(3), dropDay = today.minusDays(2);
        jdbc.execute("TRUNCATE TABLE route_summary");
        jdbc.execute("ALTER TABLE vehicle_location PARTITION BY RANGE (TO_DAYS(recorded_at)) (" + today.minusDays(10).datesUntil(today.plusDays(4))
                .map(d -> "PARTITION " + partition(d) + " VALUES LESS THAN (TO_DAYS('" + d.plusDays(1) + "'))").collect(Collectors.joining(", ")) + ")");
        long binlogBefore = binlogBytes();
        long started = System.nanoTime();
        fillDay(oldDay);
        double fill = seconds(started);
        double binlogMb = (binlogBytes() - binlogBefore) / 1048576.0;
        // 비교용 두 날은 파티션이 달라 함께 채운다 (재는 구간이 아니다)
        CompletableFuture.allOf(CompletableFuture.runAsync(() -> fillDay(deleteDay)), CompletableFuture.runAsync(() -> fillDay(dropDay))).join();
        int rows = count("SELECT COUNT(*) FROM vehicle_location PARTITION (" + partition(oldDay) + ")");
        double rawMb = fileMb("vehicle_location#p#" + partition(oldDay));

        List<Double> jobs = new ArrayList<>();
        List<String> states = new ArrayList<>();
        for (int i = 0; i < 2; i++) { // 잡은 앱과 같은 코드를 이 JVM 에서 직접 부르지 않고, 앱을 한 번 띄워 돌린다
            app = startApp("--recycle.tracking.schedules=false", "--experiment.run-cleanup=true");
            await(Duration.ofMinutes(5), () -> cleanupSeconds() > 0); // health 는 ApplicationRunner 가 끝나기 전에 200 이 된다
            jobs.add(cleanupSeconds());
            app.destroyForcibly().waitFor();
            states.add(state());
        }
        int summaries = count("SELECT COUNT(*) FROM route_summary WHERE date = '" + oldDay + "'");
        double jsonMb = jdbc.queryForObject("SELECT SUM(JSON_STORAGE_SIZE(simplified_path)) / 1048576 FROM route_summary", Double.class);
        int remaining = count("SELECT COUNT(*) FROM vehicle_location WHERE recorded_at < '" + oldDay.plusDays(1) + "'");

        // 같은 양의 하루를 DELETE 로
        long deleteStart = System.nanoTime();
        jdbc.update("DELETE FROM vehicle_location WHERE recorded_at >= ? AND recorded_at < ?", deleteDay.atStartOfDay(), deleteDay.plusDays(1).atStartOfDay());
        double delete = seconds(deleteStart);
        double afterDelete = fileMb("vehicle_location#p#" + partition(deleteDay));
        long dropStart = System.nanoTime();
        jdbc.execute("ALTER TABLE vehicle_location DROP PARTITION " + partition(dropDay)); // DROP 시간만 따로 (잡에는 요약 시간이 섞여 있다)
        double drop = seconds(dropStart);

        write("2-7-disk-cleanup.md", """
                | 항목 | 값 |
                |---|---|
                | 하루 행 수 (100대 × 5초 × 24시간) | %,d |
                | vehicle_location 하루 파티션 파일 | **%.0f MB** (행당 %.0f 바이트) |
                | 그동안 쌓인 MySQL binlog | %.0f MB |
                | 요약 행 / simplified_path 합계 | %d / %.1f MB (원본의 %.1f%%, 1/%.0f) |
                | 하루치 넣는 데 걸린 시간 | %.1f초 |
                | 정리 잡 1회차 / 2회차 | %.1f초 / %.1f초 |
                | 2회차 뒤 파티션 · 행 수 · 요약 체크섬이 1회차와 같은가 | %s |
                | 정리 뒤 그날 남은 원본 | %d |
                | 하루치 지우기: DROP PARTITION | **%.2f초** |
                | 하루치 지우기: DELETE | **%.1f초**, 끝난 뒤 파일 크기 %.0f MB |
                """.formatted(rows, rawMb, rawMb * 1048576 / rows, binlogMb, summaries, jsonMb, 100 * jsonMb / rawMb, rawMb / jsonMb, fill, jobs.get(0), jobs.get(1),
                states.get(0).equals(states.get(1)) ? "같다" : "다르다", remaining, drop, delete, afterDelete));
        jdbc.execute("TRUNCATE TABLE route_summary");
        assertThat(states.get(0)).isEqualTo(states.get(1));
        assertThat(summaries).isEqualTo(VEHICLES);
        assertThat(remaining).isZero();
    }

    /** 100대가 5초마다 찍은 하루. 실제처럼 시각 순서로 넣는다 (차량 순서로 넣으면 페이지가 꽉 차서 작게 나온다). */
    private static void fillDay(LocalDate day) {
        for (int hour = 0; hour < 24; hour++) {
            jdbc.update("""
                    INSERT INTO vehicle_location (vehicle_id, recorded_at, lat, lng, speed_kmh, heading, dispatch_id, received_at)
                    WITH RECURSIVE t (n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM t WHERE n < 719)
                    SELECT v.vehicle_id, ? + INTERVAL (t.n * 5) SECOND + INTERVAL MOD(v.vehicle_id, 100) * 10000 MICROSECOND,
                           37.4 + MOD(v.vehicle_id, 100) * 0.002 + t.n * 0.0001 + RAND() * 0.0001, 126.8 + t.n * 0.0002 + RAND() * 0.0001,
                           ROUND(20 + RAND() * 40, 1), ROUND(RAND() * 360, 1), 1, ? + INTERVAL (t.n * 5) SECOND
                    FROM t JOIN vehicle v ON v.plate LIKE 'GPS-%' ORDER BY t.n, v.vehicle_id""", day.atTime(hour, 0), day.atTime(hour, 0));
        }
    }

    private static String partition(LocalDate day) {
        return "p" + day.toString().replace("-", "");
    }

    /** 실제 .ibd 파일 크기 */
    private static double fileMb(String table) {
        return jdbc.queryForObject("SELECT FILE_SIZE / 1048576 FROM information_schema.INNODB_TABLESPACES WHERE NAME = CONCAT(DATABASE(), '/', ?)", Double.class, table);
    }

    /** 서버의 binlog 합계. 다른 작업이 같은 서버에 쓰면 그것도 섞인다. */
    private static long binlogBytes() {
        try {
            return jdbc.queryForList("SHOW BINARY LOGS").stream().mapToLong(r -> ((Number) r.get("File_size")).longValue()).sum();
        } catch (org.springframework.dao.DataAccessException e) {
            return 0; // binlog 가 꺼져 있다
        }
    }

    private static String state() {
        return jdbc.queryForList("SELECT PARTITION_NAME FROM information_schema.PARTITIONS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vehicle_location'", String.class)
                + " " + count("SELECT COUNT(*) FROM vehicle_location") + " " + jdbc.queryForList("CHECKSUM TABLE route_summary");
    }

    // ───────────────────────── 시뮬레이터 · lag ─────────────────────────

    record Point(long vehicleId, long at) {
    }

    record Request(double at, int status, double ms) {
    }

    record Lag(double at, long lag) {
    }

    record Run(JsonNode json, List<Request> log, List<Point> points, List<Lag> lag) {

        int requests() {
            return json.get("requests").asInt();
        }

        int accepted() {
            return json.get("acceptedPoints").asInt();
        }

        String ms(String name) {
            return json.get(name).asText();
        }

        long maxLag() {
            return lag.stream().mapToLong(Lag::lag).max().orElse(0);
        }

        long p95Lag() {
            List<Long> sorted = lag.stream().map(Lag::lag).sorted().toList();
            return sorted.isEmpty() ? 0 : sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
        }
    }

    interface During {
        Void run() throws Exception;
    }

    private Run simulate(String name, String... options) throws Exception {
        return simulate(name, () -> null, options);
    }

    /** 시뮬레이터를 돌리면서 0.2초마다 lag 을 잰다. 끝나면 소비가 다 될 때까지 기다린다. */
    private Run simulate(String name, During during, String... options) throws Exception {
        Path log = OUT.resolve(name + ".csv"), output = OUT.resolve(name + ".log");
        List<String> command = new ArrayList<>(List.of(System.getenv().getOrDefault("GPS_SIM_PYTHON", "python"), "data-pipeline/scripts/gps_simulator.py",
                "--url", "http://localhost:" + PORT, "--log", log.toString()));
        command.addAll(List.of(options));
        Process simulator = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        List<Lag> lags = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> sampler = pool.submit(() -> {
                boolean running = true;
                while (running && !Thread.currentThread().isInterrupted()) {
                    running = simulator.isAlive();
                    try {
                        long lag = lag();
                        synchronized (lags) {
                            lags.add(new Lag(System.currentTimeMillis() / 1000.0, lag));
                        }
                        if (lag > 0) running = true; // 다 비워질 때까지 계속 잰다
                    } catch (Exception e) {
                        running = true; // 브로커가 멈춘 구간
                    }
                    Thread.sleep(200);
                }
                return null;
            });
            Future<Void> action = pool.submit(during::run);
            assertThat(simulator.waitFor(240, TimeUnit.SECONDS)).isTrue();
            assertThat(simulator.exitValue()).as(Files.readString(output)).isZero();
            action.get();
            sampler.get(60, TimeUnit.SECONDS);
        } finally {
            simulator.destroyForcibly();
            pool.shutdownNow();
        }
        JsonNode json = JSON.readTree(Files.readAllLines(output).stream().filter(l -> l.startsWith("{")).findFirst().orElseThrow());
        List<Request> requests = Files.readAllLines(log).stream().skip(1).map(l -> l.split(","))
                .map(c -> new Request(Double.parseDouble(c[0]), Integer.parseInt(c[2]), Double.parseDouble(c[3]))).toList();
        List<Point> points = Files.readAllLines(Path.of(log + ".points.csv")).stream().skip(1).map(l -> l.split(","))
                .map(c -> new Point(Long.parseLong(c[0]), OffsetDateTime.parse(c[1]).toInstant().toEpochMilli())).toList();
        Files.write(OUT.resolve(name + ".lag.csv"), lags.stream().map(l -> l.at() + "," + l.lag()).toList());
        return new Run(json, requests, points, List.copyOf(lags));
    }

    private static long lag() throws Exception {
        return lag("tracking-location", "vehicle.location");
    }

    /** 토픽 끝 − 커밋한 오프셋 */
    private static long lag(String group, String topic) {
        try {
            Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(PREFIX + group).partitionsToOffsetAndMetadata().get();
            return ends(topic).entrySet().stream().mapToLong(e -> {
                OffsetAndMetadata at = committed.get(e.getKey());
                return e.getValue() - (at == null ? 0 : at.offset());
            }).sum();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<TopicPartition, Long> ends(String topic) throws Exception {
        Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
        for (int p = 0; p < (topic.equals("vehicle.location") ? 6 : 3); p++) latest.put(new TopicPartition(PREFIX + topic, p), OffsetSpec.latest());
        Map<TopicPartition, Long> ends = new HashMap<>();
        admin.listOffsets(latest).all().get().forEach((p, info) -> ends.put(p, info.offset()));
        return ends;
    }

    private static long messages() throws Exception {
        return ends("manifest.events").values().stream().mapToLong(Long::longValue).sum();
    }

    private static int distinctOutboxIds(List<Long> manifestIds) throws Exception {
        Set<Long> wanted = new HashSet<>(manifestIds), ids = new HashSet<>();
        Map<TopicPartition, Long> ends = ends("manifest.events");
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA), new StringDeserializer(), new StringDeserializer())) {
            consumer.assign(ends.keySet());
            consumer.seekToBeginning(ends.keySet());
            while (ends.entrySet().stream().anyMatch(e -> consumer.position(e.getKey()) < e.getValue())) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofSeconds(1))) {
                    if (wanted.contains(Long.valueOf(r.key()))) ids.add(JSON.readTree(r.value()).get("outboxId").asLong());
                }
            }
        }
        return ids.size();
    }

    // ───────────────────────── 검증 ─────────────────────────

    private void assertSaved(Run run) throws Exception {
        await(Duration.ofSeconds(30), () -> missing(run) == 0);
        assertThat(run.json().get("unsentPoints").asInt()).as("끝내 못 보낸 점").isZero();
    }

    /** 202 를 받은 점 중 DB 에 없는 것 */
    private static int missing(Run run) {
        Set<Point> saved = new HashSet<>(jdbc.query("SELECT vehicle_id, recorded_at FROM vehicle_location",
                (rs, n) -> new Point(rs.getLong(1), rs.getObject(2, LocalDateTime.class).atZone(SEOUL).toInstant().toEpochMilli())));
        return (int) new HashSet<>(run.points()).stream().filter(p -> !saved.contains(p)).count();
    }

    private static int rows() {
        return count("SELECT COUNT(*) FROM vehicle_location");
    }

    private static int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private static int unpublished() {
        return count("SELECT COUNT(*) FROM outbox WHERE published_at IS NULL");
    }

    private static int reflected(List<Long> manifestIds) {
        List<Object> statuses = redis.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) c -> {
            for (Long id : manifestIds) c.hashCommands().hGet(("manifest:status:" + id).getBytes(), "status".getBytes());
            return null;
        });
        return (int) statuses.stream().filter("CANCELLED"::equals).count();
    }

    private static String publishDelay() {
        List<Double> ms = jdbc.queryForList("SELECT TIMESTAMPDIFF(MICROSECOND, created_at, published_at) / 1000 FROM outbox ORDER BY 1", Double.class);
        return "%.0f / %.0f / %.0f".formatted(ms.get(ms.size() / 2), ms.get((int) (ms.size() * 0.95)), ms.get(ms.size() - 1));
    }

    private static String delay() throws Exception {
        return "%.0f / %.0f".formatted(metric("tracking_location_delay_seconds", "quantile=\"0.5\"") * 1000, metric("tracking_location_delay_seconds", "quantile=\"0.95\"") * 1000);
    }

    private static double metric(String name, String label) throws Exception {
        double sum = 0;
        for (String line : get("/actuator/prometheus").body().split("\n")) {
            if (line.startsWith(name + "{") && line.contains(label)) sum += Double.parseDouble(line.substring(line.lastIndexOf(' ')));
        }
        return sum;
    }

    private static double cleanupSeconds() {
        try {
            return metric("experiment_cleanup_seconds", "");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static double seconds(long since) {
        return (System.nanoTime() - since) / 1e9;
    }

    private static void await(Duration limit, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(limit + " 안에 끝나야 한다").isLessThan(deadline);
            Thread.sleep(300);
        }
    }

    private static void write(String file, CharSequence text) throws Exception {
        Files.writeString(OUT.resolve(file), text);
        System.out.println(file + "\n" + text);
    }

    // ───────────────────────── 데이터 · 프로세스 ─────────────────────────

    /** 시드 운반 회사(그린운수)에 차량 100대와 오늘의 CONFIRMED 배차(정지점 3곳)를 만든다. 전에 만든 것은 지우고 새로 만든다. */
    private static void fleet() {
        jdbc.update("DELETE s FROM route_stop s JOIN dispatch d ON d.dispatch_id = s.dispatch_id JOIN vehicle v ON v.vehicle_id = d.vehicle_id WHERE v.plate LIKE 'GPS-%'");
        jdbc.update("DELETE d FROM dispatch d JOIN vehicle v ON v.vehicle_id = d.vehicle_id WHERE v.plate LIKE 'GPS-%'");
        jdbc.update("DELETE FROM vehicle WHERE plate LIKE 'GPS-%'");
        jdbc.update("DELETE h FROM manifest_history h JOIN manifest m ON m.manifest_id = h.manifest_id WHERE m.memo = 'GPS 실험'");
        jdbc.update("DELETE FROM manifest WHERE memo = 'GPS 실험'");
        List<Long> emitters = jdbc.queryForList("SELECT company_id FROM company WHERE biz_no LIKE 'W4-E-%' ORDER BY company_id", Long.class);
        long transporter = company("SYNTH-T-0001"), processor = company("SYNTH-P-0001");
        for (int i = 0; i < VEHICLES; i++) {
            jdbc.update("INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng) SELECT company_id, ?, 5000, lat, lng FROM company WHERE company_id = ?",
                    "GPS-%03d".formatted(i), transporter);
            long vehicle = jdbc.queryForObject("SELECT vehicle_id FROM vehicle WHERE plate = ?", Long.class, "GPS-%03d".formatted(i));
            jdbc.update("""
                    INSERT INTO dispatch (vehicle_id, dispatch_date, processor_id, status, assigned_kg, total_meters, version, created_at, updated_at)
                    VALUES (?, ?, ?, 'CONFIRMED', 0, 0, 1, NOW(6), NOW(6))""", vehicle, LocalDate.now(SEOUL), processor);
            long dispatch = jdbc.queryForObject("SELECT dispatch_id FROM dispatch WHERE vehicle_id = ?", Long.class, vehicle);
            for (int seq = 1; seq <= 3; seq++) {
                manifest(emitters.get((i * 3 + seq) % emitters.size()), transporter, processor);
                jdbc.update("""
                        INSERT INTO route_stop (dispatch_id, seq, manifest_id, eta, arrival, departure)
                        SELECT ?, ?, MAX(manifest_id), NOW(6), NOW(6), NOW(6) FROM manifest""", dispatch, seq);
            }
        }
    }

    private static long company(String bizNo) {
        return jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = ?", Long.class, bizNo);
    }

    private static void manifest(long emitter, long transporter, long processor) {
        jdbc.update("""
                INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, memo, version, created_at, updated_at)
                SELECT ?, ?, ?, waste_type_id, 100, 'ASSIGNED', 'GPS 실험', 1, NOW(6), NOW(6) FROM waste_type WHERE code = '51-01'""", emitter, transporter, processor);
    }

    private static List<Long> manifests(int n) {
        long emitter = company("SYNTH-E-0001"), transporter = company("SYNTH-T-0001"), processor = company("SYNTH-P-0001");
        long last = jdbc.queryForObject("SELECT MAX(manifest_id) FROM manifest", Long.class);
        jdbc.update("""
                INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, memo, version, created_at, updated_at)
                WITH RECURSIVE t (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t WHERE n < ?)
                SELECT ?, ?, ?, (SELECT waste_type_id FROM waste_type WHERE code = '51-01'), 100, 'ASSIGNED', 'GPS 실험', 1, NOW(6), NOW(6) FROM t""",
                n, emitter, transporter, processor);
        return jdbc.queryForList("SELECT manifest_id FROM manifest WHERE manifest_id > ? ORDER BY manifest_id", Long.class, last);
    }

    /** 관리자 API 로 하나씩 취소한다. perSecond = 0 이면 8개 스레드로 한꺼번에. 걸린 초를 돌려준다. */
    private static double cancelAll(List<Long> ids, int perSecond) throws Exception {
        String token = JSON.readTree(HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/api/auth/login")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"admin@recycle.com\",\"password\":\"1234\"}")).build(), HttpResponse.BodyHandlers.ofString()).body())
                .get("accessToken").asText();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        long start = System.nanoTime();
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            if (perSecond > 0) Thread.sleep(Math.max(0, (long) (i * 1000.0 / perSecond - (System.nanoTime() - start) / 1e6)));
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/api/manifests/" + ids.get(i) + "/transitions"))
                    .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"to\":\"CANCELLED\",\"version\":1}")).build();
            results.add(pool.submit(() -> HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()));
        }
        for (Future<Integer> r : results) assertThat(r.get()).isEqualTo(200);
        pool.shutdown();
        return seconds(start);
    }

    private static Process startApp(String... options) throws Exception {
        Path extra = OUT.resolve("experiment-classes"); // 실험용 클래스 두 개만 운영 클래스패스에 얹는다
        for (Class<?> c : List.of(DirectInsertPublisher.class, CleanupOnStart.class)) {
            String file = c.getName().replace('.', '/') + ".class";
            Files.createDirectories(extra.resolve(file).getParent());
            try (var in = c.getClassLoader().getResourceAsStream(file)) {
                Files.copy(in, extra.resolve(file), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Path args = OUT.resolve("app.args");
        Files.writeString(args, "-cp \"" + (System.getProperty("app.classpath") + java.io.File.pathSeparator + extra.toAbsolutePath()).replace("\\", "\\\\")
                + "\"\ncom.example.RecycleProject.RecycleProjectApplication\n",
                System.getProperty("os.name").startsWith("Windows") ? Charset.forName(System.getProperty("native.encoding")) : StandardCharsets.UTF_8);
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx512m", "@" + args,
                "--server.port=" + PORT, "--mqtt.enabled=false", "--spring.data.redis.database=" + REDIS_DB, "--recycle.tracking.topic-prefix=" + PREFIX,
                "--spring.jpa.show-sql=false", "--logging.level.root=warn", "--logging.level.com.example.RecycleProject=warn",
                "--logging.level.org.hibernate.SQL=warn", "--logging.level.org.hibernate.orm.jdbc.bind=warn"));
        command.addAll(List.of(options));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(Map.of("SPRING_DATASOURCE_URL", DB_URL, "SPRING_DATASOURCE_USERNAME", DB_USER,
                "SPRING_DATASOURCE_PASSWORD", DB_PASSWORD, "JWT_SECRET", "0123456789abcdef".repeat(4)));
        Process process = builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(OUT.resolve("app.log").toFile())).start();
        try {
            await(Duration.ofSeconds(120), () -> {
                assertThat(process.isAlive()).as("앱이 뜨지 않았다: " + OUT.resolve("app.log")).isTrue();
                try {
                    return get("/actuator/health").statusCode() == 200 && (List.of(options).contains("--recycle.tracking.schedules=false") || consuming());
                } catch (Exception e) {
                    return false;
                }
            });
        } catch (AssertionError e) {
            process.destroyForcibly();
            throw e;
        }
        return process;
    }

    /** 위치 소비자가 파티션 6개를 다 맡았는가 (토픽 생성 · 리밸런스가 끝나기 전에 재면 lag 이 부풀려진다) */
    private static boolean consuming() throws Exception {
        return admin.describeConsumerGroups(List.of(PREFIX + "tracking-location")).all().get().values().iterator().next().members().stream()
                .mapToInt(m -> m.assignment().topicPartitions().size()).sum() == 6;
    }

    private static HttpResponse<String> get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + path)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

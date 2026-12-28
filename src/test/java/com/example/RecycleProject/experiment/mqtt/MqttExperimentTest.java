package com.example.RecycleProject.experiment.mqtt;

import com.example.RecycleProject.ScaleFixture;
import com.jayway.jsonpath.JsonPath;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MQTT 계근 실험 (docs/mqtt-experiments.md, 계약 §6). 실제 앱 프로세스 + 실제 Mosquitto + 파이썬 시뮬레이터.
 * 앱을 따로 띄우는 이유: "강제 종료" 는 같은 JVM 안에서 흉내 낼 수 없다 (컨텍스트를 닫으면 처리 중이던 메시지를 얌전히 끝낸다).
 * 실행: docker compose up -d mosquitto → ./gradlew mqttExperiment. 전용 스키마 recycle_exp_mqtt 를 쓰고 만든 행은 지운다.
 */
@Tag("mqtt-experiment")
class MqttExperimentTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Path OUT = Path.of("build/mqtt");
    private static final String DB_URL = System.getenv("SPRING_DATASOURCE_URL");
    private static final String DB_USER = System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", "root");
    private static final String DB_PASSWORD = System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", "1234");
    private static final int PORT = 18099;

    private final HttpClient http = HttpClient.newHttpClient();
    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private ScaleFixture f;
    private String clientId;
    private Process app;

    /** 트럭 → 그 트럭의 인계서들 */
    private final Map<String, List<Long>> loads = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(OUT);
        clientId = "experiment-" + System.nanoTime();
        app = startApp(); // 스키마도 앱(Flyway)이 만든다
        dataSource = new SingleConnectionDataSource(DB_URL, DB_USER, DB_PASSWORD, true);
        jdbc = new JdbcTemplate(dataSource);
        f = new ScaleFixture(jdbc);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (app != null) app.destroyForcibly().waitFor();
        if (f != null) f.cleanUp();
        if (dataSource != null) dataSource.destroy();
        try (MqttClient client = new MqttClient("tcp://localhost:1883", clientId, new MemoryPersistence())) { // 브로커에 남은 세션 지우기
            client.connect(new MqttConnectOptions());
            client.disconnect();
        }
    }

    @Test
    @DisplayName("1. 문제 주입: 중복 10% · 순서 역전 5% · 지연 5% · 깨진 JSON 3% · 값 오류 3%")
    void faults() throws Exception {
        Path plan = trucks(1000);
        Process simulator = simulate("faults", plan, "--rate", "50", "--duplicate", "0.1", "--late", "0.05", "--delayed", "0.05", "--broken", "0.03", "--invalid", "0.03");
        String sent = finish(simulator, "faults");
        report("1. 문제 주입 (1000대, 초당 50건)", "faults", sent, null);
    }

    @Test
    @DisplayName("2. 발행 중 앱 강제 종료 → 30초 중단 → 재시작 (중복 10%)")
    void downtime() throws Exception {
        Path plan = trucks(1000);
        Process simulator = simulate("downtime", plan, "--rate", "25", "--duplicate", "0.1");
        Thread.sleep(6_000);
        app.destroyForcibly().waitFor(); // SIGKILL 과 같다: 처리 중이던 트랜잭션 · ACK 가 그대로 끊긴다
        int before = f.count("reading_log", "processor_id = ?", f.processor);
        Thread.sleep(30_000);
        assertThat(f.count("reading_log", "processor_id = ?", f.processor)).isEqualTo(before);
        app = startApp();
        long up = System.nanoTime();
        String sent = finish(simulator, "downtime");
        waitUntilDrained(sent);
        report("2. 앱 강제 종료 → 30초 중단 (1000대, 초당 25건)", "downtime", sent,
                "종료 전 처리 %d건, 재시작 뒤 %.1f초 안에 밀린 메시지까지 모두 처리".formatted(before, (System.nanoTime() - up) / 1e9));
    }

    // ───────────────────────── 검증 · 표 ─────────────────────────

    private void report(String title, String name, String sent, String note) throws Exception {
        waitUntilDrained(sent);
        Map<String, Integer> kinds = new HashMap<>();
        Map<String, Double> publishedAt = new HashMap<>(); // 처음 보낸 시각
        List<String> uniqueIds = new ArrayList<>();
        for (String line : Files.readAllLines(OUT.resolve(name + "-sent.csv")).stream().skip(1).toList()) {
            String[] c = line.split(",");
            kinds.merge(c[0], 1, Integer::sum);
            if (publishedAt.putIfAbsent(c[1], Double.parseDouble(c[2])) == null && !c[0].equals("broken")) uniqueIds.add(c[1]);
        }
        int trucks = kinds.getOrDefault("normal", 0) + kinds.getOrDefault("delayed", 0);
        int manifests = loads.values().stream().mapToInt(List::size).sum();

        int lost = 0;
        for (String id : uniqueIds) if (f.count("mqtt_message", "message_id = ?", id) == 0) lost++;
        int broken = f.count("pending_reading", "processor_id = ? AND message_id LIKE 'invalid-%'", f.processor);
        lost += kinds.getOrDefault("broken", 0) - broken;
        int weighed = f.count("weighing", "processor_id = ?", f.processor);
        int doubled = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (SELECT h.manifest_id FROM manifest_history h JOIN manifest m ON m.manifest_id = h.manifest_id
                WHERE m.emitter_id = ? AND h.kind = 'TRANSITION' GROUP BY h.manifest_id HAVING COUNT(*) > 1) x""", Integer.class, f.emitter);
        int notReceived = f.count("manifest", "emitter_id = ? AND status <> 'RECEIVED'", f.emitter);
        int wrongSum = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (SELECT message_id FROM weighing WHERE processor_id = ?
                GROUP BY message_id HAVING SUM(net_kg) <> MAX(truck_net_kg)) x""", Integer.class, f.processor);
        Map<String, Integer> results = new HashMap<>();
        jdbc.query("SELECT result, COUNT(*) FROM reading_log WHERE processor_id = ? GROUP BY result",
                rs -> { results.put(rs.getString(1), rs.getInt(2)); }, f.processor);

        // 앱이 받은 시각 → 마지막 인계서의 RECEIVED 이력, 처음 발행한 시각 → 같은 이력
        List<Double> handle = new ArrayList<>(), endToEnd = new ArrayList<>(), warm = new ArrayList<>();
        double start = publishedAt.values().stream().mapToDouble(d -> d).min().orElseThrow();
        StringBuilder each = new StringBuilder("messageId,publishedAt,receivedAt,doneAt\n"); // 느린 메시지를 따로 살펴볼 때 쓴다
        jdbc.query("""
                SELECT l.message_id, l.received_at, MAX(h.at) FROM reading_log l
                JOIN weighing w ON w.message_id = l.message_id
                JOIN manifest_history h ON h.manifest_id = w.manifest_id AND h.kind = 'TRANSITION'
                WHERE l.processor_id = ? AND l.result = 'MATCHED' GROUP BY l.message_id, l.received_at""", rs -> {
            double receivedAt = epoch(rs.getObject(2, LocalDateTime.class)), done = epoch(rs.getObject(3, LocalDateTime.class));
            each.append("%s,%.6f,%.6f,%.6f\n".formatted(rs.getString(1), publishedAt.get(rs.getString(1)), receivedAt, done));
            handle.add((done - receivedAt) * 1000);
            endToEnd.add((done - publishedAt.get(rs.getString(1))) * 1000);
            if (publishedAt.get(rs.getString(1)) - start >= 10) warm.add((done - publishedAt.get(rs.getString(1))) * 1000);
        }, f.processor);
        Files.writeString(OUT.resolve(name + "-each.csv"), each);

        String table = """
                ## %s

                | 항목 | 값 |
                |---|---|
                | 보낸 메시지 | %s |
                | 트럭 · 인계서 | %d대 · %d건 |
                | 수신 결과 | %s |
                | 유실 (보냈는데 처리 기록이 없는 messageId) | **%d** |
                | 중복 (두 번 전이된 인계서) | **%d** |
                | 계근 행 / 인계서 | %d / %d |
                | RECEIVED 가 안 된 인계서 | %d |
                | 배분 합계 ≠ 트럭 순중량 | %d |
                | 수신 → RECEIVED ms (p50 / p95 / p99 / 최대) | %s |
                | 발행 → RECEIVED ms (p50 / p95 / p99 / 최대) | %s |
                | 위와 같음, 발행 시작 10초 뒤부터 | %s |
                | 수신 → 커밋 평균 ms (앱 타이머, 마지막 기동 뒤 모든 메시지) | %.1f |
                %s
                """.formatted(title, sent.strip(), trucks, manifests, new java.util.TreeMap<>(results), lost, doubled, weighed, manifests,
                notReceived, wrongSum, percentiles(handle), percentiles(endToEnd), percentiles(warm), meanMillis(), note == null ? "" : "\n" + note + "\n");
        Files.writeString(OUT.resolve(name + ".md"), table);
        System.out.println(table);

        assertThat(lost).as("유실").isZero();
        assertThat(doubled).as("중복").isZero();
        assertThat(notReceived).isZero();
        assertThat(wrongSum).isZero();
        assertThat(weighed).isEqualTo(manifests);
        assertThat(results.get("MATCHED")).isEqualTo(trucks);
        assertThat(results.getOrDefault("LATE_IGNORED", 0)).isEqualTo(kinds.getOrDefault("late", 0));
        assertThat(results.getOrDefault("PENDING", 0)).isEqualTo(kinds.getOrDefault("broken", 0) + kinds.getOrDefault("invalid", 0));
        // 강제 종료 때는 커밋 뒤 · ACK 전에 끊긴 메시지를 브로커가 다시 보내므로 주입한 것보다 많을 수 있다
        assertThat(results.getOrDefault("DUPLICATE_IGNORED", 0)).isGreaterThanOrEqualTo(kinds.getOrDefault("duplicate", 0));
    }

    private static String percentiles(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        return "%.1f / %.1f / %.1f / %.1f".formatted(at(sorted, 0.50), at(sorted, 0.95), at(sorted, 0.99), at(sorted, 1.0));
    }

    private static double at(List<Double> sorted, double p) {
        return sorted.get(Math.max(0, (int) Math.ceil(sorted.size() * p) - 1));
    }

    private static double epoch(LocalDateTime at) {
        var z = at.atZone(SEOUL);
        return z.toEpochSecond() + z.getNano() / 1e9;
    }

    private double meanMillis() throws Exception {
        double count = 0, sum = 0;
        for (String line : get("/actuator/prometheus").body().split("\n")) {
            if (line.startsWith("mqtt_reading_process_seconds_count")) count += Double.parseDouble(line.substring(line.lastIndexOf(' ')));
            if (line.startsWith("mqtt_reading_process_seconds_sum")) sum += Double.parseDouble(line.substring(line.lastIndexOf(' ')));
        }
        return sum / count * 1000;
    }

    /** 수신 기록이 보낸 수만큼 쌓일 때까지. */
    private void waitUntilDrained(String sent) throws Exception {
        int expected = JsonPath.<Integer>read(sent, "$.sent");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (f.count("reading_log", "processor_id = ?", f.processor) < expected && System.nanoTime() < deadline) Thread.sleep(100);
    }

    // ───────────────────────── 데이터 · 프로세스 ─────────────────────────

    /** 트럭 n대: 절반은 1곳, 나머지는 2~3곳을 돈다. 시뮬레이터가 읽을 CSV 를 만든다. */
    private Path trucks(int n) throws Exception {
        Random random = new Random(7);
        StringBuilder csv = new StringBuilder("processorId,scaleId,plate,grossKg,tareKg,measuredAt\n");
        jdbc.execute("START TRANSACTION");
        for (int i = 0; i < n; i++) {
            String plate = "X" + f.tag + i;
            long vehicle = f.vehicle(plate);
            int stops = random.nextBoolean() ? 1 : 2 + random.nextInt(2);
            long[] manifests = new long[stops];
            List<Long> ids = new ArrayList<>();
            for (int k = 0; k < stops; k++) {
                manifests[k] = f.manifest("IN_TRANSIT", 200 + random.nextInt(2000));
                ids.add(manifests[k]);
            }
            f.dispatch(vehicle, ScaleFixture.DAY, "CONFIRMED", manifests);
            loads.put(plate, ids);
            csv.append(f.processor).append(',').append(f.scale).append(',').append(plate).append(',')
                    .append(12000 + random.nextInt(50000) / 10.0).append(",11000.0,").append(ScaleFixture.DAY).append("T10:35:00+09:00\n");
        }
        jdbc.execute("COMMIT");
        Path plan = OUT.resolve("trucks.csv");
        Files.writeString(plan, csv);
        return plan;
    }

    private Process simulate(String name, Path plan, String... options) throws Exception {
        List<String> command = new ArrayList<>(List.of(System.getenv().getOrDefault("MQTT_SIM_PYTHON", "python"),
                "data-pipeline/scripts/scale_simulator.py", "--plan", plan.toString(), "--log", OUT.resolve(name + "-sent.csv").toString()));
        command.addAll(List.of(options));
        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(OUT.resolve(name + "-simulator.log").toFile()).start();
    }

    private static String finish(Process simulator, String name) throws Exception {
        boolean done = simulator.waitFor(180, TimeUnit.SECONDS);
        if (!done) simulator.destroyForcibly();
        String output = Files.readString(OUT.resolve(name + "-simulator.log"));
        assertThat(done && simulator.exitValue() == 0).as(output).isTrue();
        return output;
    }

    private Process startApp() throws Exception {
        Path args = OUT.resolve("app.args"); // 클래스패스가 길어 명령줄 대신 파일로 넘긴다
        Files.writeString(args, "-cp \"" + System.getProperty("app.classpath").replace("\\", "\\\\") + "\"\ncom.example.RecycleProject.RecycleProjectApplication\n",
                System.getProperty("os.name").startsWith("Windows") ? java.nio.charset.Charset.forName(System.getProperty("native.encoding")) : StandardCharsets.UTF_8);
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "@" + args,
                "--server.port=" + PORT, "--mqtt.client-id=" + clientId, "--spring.jpa.show-sql=false",
                "--logging.level.root=warn", "--logging.level.com.example.RecycleProject=warn",
                "--logging.level.org.hibernate.SQL=warn", "--logging.level.org.hibernate.orm.jdbc.bind=warn");
        builder.environment().putAll(Map.of("SPRING_DATASOURCE_URL", DB_URL, "SPRING_DATASOURCE_USERNAME", DB_USER,
                "SPRING_DATASOURCE_PASSWORD", DB_PASSWORD, "JWT_SECRET", "0123456789abcdef".repeat(4)));
        Process process = builder.redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(OUT.resolve("app.log").toFile())).start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (true) {
            if (!process.isAlive()) throw new IllegalStateException("앱이 뜨지 않았다: " + OUT.resolve("app.log"));
            try {
                if (get("/actuator/health").statusCode() == 200) return process;
            } catch (java.io.IOException e) {
                // 아직 뜨는 중
            }
            if (System.nanoTime() > deadline) {
                process.destroyForcibly();
                throw new IllegalStateException("앱이 90초 안에 뜨지 않았다");
            }
            Thread.sleep(200);
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + path)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

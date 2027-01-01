package com.example.RecycleProject;

import com.example.RecycleProject.manifest.ManifestSettlementPort;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import com.example.RecycleProject.scale.internal.service.ReadingReceiver;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static com.example.RecycleProject.ScaleFixture.DAY;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 계근 메시지 처리 규칙 (docs/mqtt-api-contract.md §1, §5b ~ §5d).
 * 브로커 없이 구독자가 부르는 ReadingReceiver 를 직접 부른다 (실제 Mosquitto 는 ./gradlew mqttExperiment). 각 테스트는 롤백된다.
 */
class ScaleReadingTest extends BaseTest {

    @Autowired private ReadingReceiver receiver;
    @Autowired private ManifestSettlementPort settlementPort;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;
    private ScaleFixture f;

    @BeforeEach
    void setUp() {
        f = new ScaleFixture(jdbc);
    }

    // ───────────────────────── 매칭 ─────────────────────────

    @Test
    @DisplayName("1건: 계근(MQTT · SINGLE) + RECEIVED, 이력 actor = system-scale, memo = MQTT 계근 scale #id")
    void single() {
        long m = f.loaded(1100);

        assertThat(receive("a", 15200, 14000)).isEqualTo(ReadingResult.MATCHED);

        assertThat(f.status(m)).isEqualTo("RECEIVED");
        Map<String, Object> w = jdbc.queryForMap("SELECT * FROM weighing WHERE manifest_id = ?", m);
        assertThat(w.get("source")).isEqualTo("MQTT");
        assertThat(w.get("allocation")).isEqualTo("SINGLE");
        assertThat(w.get("message_id")).isEqualTo(f.id("a"));
        assertThat(w.get("scale_id")).isEqualTo(f.scale);
        assertThat((BigDecimal) w.get("net_kg")).isEqualByComparingTo("1200.0");
        assertThat((BigDecimal) w.get("truck_net_kg")).isEqualByComparingTo("1200.0");
        Map<String, Object> h = jdbc.queryForMap("""
                SELECT h.from_status, h.to_status, h.memo, h.kind, u.email FROM manifest_history h
                JOIN `user` u ON u.user_id = h.actor_user_id WHERE h.manifest_id = ?""", m);
        assertThat(h).containsEntry("from_status", "IN_TRANSIT").containsEntry("to_status", "RECEIVED").containsEntry("kind", "TRANSITION")
                .containsEntry("email", "system-scale").containsEntry("memo", "MQTT 계근 scale #" + f.scale);
        assertThat(jdbc.queryForObject("SELECT first_result FROM mqtt_message WHERE message_id = ?", String.class, f.id("a"))).isEqualTo("MATCHED");
    }

    @Test
    @DisplayName("여러 건: 신고량 비율로 나누고 나머지는 마지막 정지점(가장 큰 id 가 아니라 seq 가 마지막)에, 모두 RECEIVED")
    void proportional() {
        long m1 = f.manifest("IN_TRANSIT", 100), m2 = f.manifest("IN_TRANSIT", 100), m3 = f.manifest("IN_TRANSIT", 100);
        f.dispatch(f.vehicle, DAY, "CONFIRMED", m3, m2, m1); // 정지점 순서는 id 의 반대

        assertThat(receive("a", 11000, 10000)).isEqualTo(ReadingResult.MATCHED);

        assertThat(net(m3)).isEqualByComparingTo("333.3");
        assertThat(net(m2)).isEqualByComparingTo("333.3");
        assertThat(net(m1)).isEqualByComparingTo("333.4");
        assertThat(f.count("weighing", "message_id = ? AND allocation = 'PROPORTIONAL' AND truck_net_kg = 1000 AND gross_kg = 11000 AND tare_kg = 10000", f.id("a")))
                .isEqualTo(3);
        for (long m : List.of(m1, m2, m3)) assertThat(f.status(m)).isEqualTo("RECEIVED");
    }

    @Test
    @DisplayName("같은 배차에서 IN_TRANSIT 만 대상: 취소 · 인수 전 · 다른 처리 회사 건에는 나누지 않는다")
    void onlyInTransit() {
        long moving = f.manifest("IN_TRANSIT", 500), assigned = f.manifest("ASSIGNED", 500), cancelled = f.manifest("CANCELLED", 500);
        long elsewhere = f.manifest("IN_TRANSIT", 500, f.otherProcessor);
        f.dispatch(f.vehicle, DAY, "CONFIRMED", assigned, moving, cancelled, elsewhere);

        assertThat(receive("a", 10500, 10000)).isEqualTo(ReadingResult.MATCHED);

        assertThat(net(moving)).isEqualByComparingTo("500.0");
        assertThat(f.status(assigned)).isEqualTo("ASSIGNED");
        assertThat(f.status(elsewhere)).isEqualTo("IN_TRANSIT");
        assertThat(f.weighings(assigned) + f.weighings(cancelled) + f.weighings(elsewhere)).isZero();
    }

    @Test
    @DisplayName("계근한 날(KST)의 배차만 본다: 전날 배차의 IN_TRANSIT 은 후보가 아니고, UTC 로 온 새벽 계근은 서울 날짜로 찾는다")
    void byMeasurementDate() {
        long yesterday = f.manifest("IN_TRANSIT", 100), today = f.manifest("IN_TRANSIT", 100);
        f.dispatch(f.vehicle, DAY.minusDays(1), "CONFIRMED", yesterday);
        f.dispatch(f.vehicle, DAY, "CONFIRMED", today);

        String utc = new String(f.body(f.id("a"), 10100, 10000), StandardCharsets.UTF_8).replace("2027-05-03T10:35:00+09:00", "2027-05-02T20:00:00Z");
        assertThat(receiver.receive(f.topic(), utc.getBytes(StandardCharsets.UTF_8))).isEqualTo(ReadingResult.MATCHED);
        assertThat(f.status(today)).isEqualTo("RECEIVED");
        assertThat(f.status(yesterday)).isEqualTo("IN_TRANSIT");
    }

    // ───────────────────────── 보류 ─────────────────────────

    @Test
    @DisplayName("UNKNOWN_SCALE: 다른 회사 계근기, 없는 계근기, 토픽과 본문의 번호가 다름")
    void unknownScale() {
        long m = f.loaded(1000);
        assertPending(receiver.receive(ScaleFixture.topic(f.processor, f.otherScale), f.body(f.id("a"), f.otherScale, f.plate, 11000, 10000, DAY)), "a", "UNKNOWN_SCALE");
        assertPending(receiver.receive(ScaleFixture.topic(f.processor, 999999999), f.body(f.id("b"), 999999999, f.plate, 11000, 10000, DAY)), "b", "UNKNOWN_SCALE");
        assertPending(receiver.receive(ScaleFixture.topic(f.processor, f.otherScale), f.body(f.id("c"), 11000, 10000)), "c", "UNKNOWN_SCALE");
        assertThat(f.status(m)).isEqualTo("IN_TRANSIT");
    }

    @Test
    @DisplayName("NO_CANDIDATE: 모르는 차량, 배차 없음, PLANNED 배차, 인수 전, 배차 없이 1건")
    void noCandidate() {
        assertPending(receiver.receive(f.topic(), f.body(f.id("a"), "없는번호", 11000, 10000, DAY)), "a", "NO_CANDIDATE");
        assertPending(receive("b", 11000, 10000), "b", "NO_CANDIDATE");

        long planned = f.manifest("REQUESTED", 100), assigned = f.manifest("ASSIGNED", 100);
        f.dispatch(f.vehicle, DAY, "PLANNED", planned);
        assertPending(receive("c", 11000, 10000), "c", "NO_CANDIDATE");
        f.dispatch(f.vehicle, DAY.plusDays(1), "CONFIRMED", assigned);
        assertPending(receiver.receive(f.topic(), f.body(f.id("d"), f.plate, 11000, 10000, DAY.plusDays(1))), "d", "NO_CANDIDATE");

        long alone = f.manifest("IN_TRANSIT", 100);
        assertPending(receive("e", 11000, 10000), "e", "NO_CANDIDATE");
        assertThat(f.status(alone)).isEqualTo("IN_TRANSIT");
    }

    @Test
    @DisplayName("MULTIPLE_CANDIDATES: 같은 운반 회사가 배차 없이 싣고 오는 건이 2건 이상 (다른 날 배차에 든 건은 세지 않는다)")
    void multipleCandidates() {
        long dispatched = f.manifest("IN_TRANSIT", 100);
        f.dispatch(f.vehicle, DAY.minusDays(1), "CONFIRMED", dispatched);
        f.manifest("IN_TRANSIT", 100);
        assertPending(receive("a", 11000, 10000), "a", "NO_CANDIDATE"); // 배차 없는 건은 1건뿐
        f.manifest("IN_TRANSIT", 100);
        assertPending(receive("b", 11000, 10000), "b", "MULTIPLE_CANDIDATES");
    }

    @Test
    @DisplayName("INVALID_PAYLOAD: 원문 그대로 저장, 깨진 JSON 이 다시 오면 중복으로 걸린다")
    void invalidPayload() {
        long m = f.loaded(1000);
        assertPending(receive("a", 10000, 11000), "a", "INVALID_PAYLOAD"); // tare > gross
        assertThat(f.status(m)).isEqualTo("IN_TRANSIT");

        String broken = "{\"messageId\": \"" + f.tag + " 깨짐";
        byte[] raw = broken.getBytes(StandardCharsets.UTF_8);
        assertThat(receiver.receive(f.topic(), raw)).isEqualTo(ReadingResult.PENDING);
        assertThat(receiver.receive(f.topic(), raw)).isEqualTo(ReadingResult.DUPLICATE_IGNORED);
        Map<String, Object> p = jdbc.queryForMap("SELECT * FROM pending_reading WHERE raw_payload = ?", broken);
        assertThat((String) p.get("message_id")).startsWith("invalid-").hasSize(40);
        assertThat(f.results((String) p.get("message_id"))).containsExactly("PENDING", "DUPLICATE_IGNORED");
        assertThat(f.count("reading_log", "message_id = ? AND pending_id = ?", p.get("message_id"), p.get("pending_id"))).isEqualTo(2);
    }

    @Test
    @DisplayName("없는 처리 회사의 토픽도 버리지 않고 보류로 남긴다")
    void unknownProcessor() {
        assertPending(receiver.receive("scale/987654321/1/reading", f.body(f.id("a"), 1, f.plate, 11000, 10000, DAY)), "a", "UNKNOWN_SCALE");
        assertPending(receiver.receive("scale/x/y/reading", f.body(f.id("b"), 11000, 10000)), "b", "INVALID_PAYLOAD");
    }

    // ───────────────────────── 중복 · 늦은 계근 ─────────────────────────

    @Test
    @DisplayName("같은 messageId 3번: 계근 1건 · 전이 1번, 수신 기록은 3줄")
    void duplicates() {
        long m = f.loaded(1000);
        assertThat(receive("a", 11000, 10000)).isEqualTo(ReadingResult.MATCHED);
        assertThat(receive("a", 11000, 10000)).isEqualTo(ReadingResult.DUPLICATE_IGNORED);
        assertThat(receive("a", 99000, 10000)).isEqualTo(ReadingResult.DUPLICATE_IGNORED); // 값이 달라도 번호가 기준
        assertThat(f.weighings(m)).isEqualTo(1);
        assertThat(net(m)).isEqualByComparingTo("1000.0");
        assertThat(f.history(m, "TRANSITION")).isEqualTo(1);
        assertThat(f.history(m, "WARNING")).isZero();
        assertThat(f.results(f.id("a"))).containsExactly("MATCHED", "DUPLICATE_IGNORED", "DUPLICATE_IGNORED");
    }

    @Test
    @DisplayName("대소문자만 다른 messageId 는 다른 메시지다 (콜레이션이 ai_ci 면 하나를 잃는다)")
    void messageIdIsCaseSensitive() {
        f.loaded(1000);
        assertThat(receive("abc", 11000, 10000)).isEqualTo(ReadingResult.MATCHED);
        assertThat(receive("ABC", 11000, 10000)).isEqualTo(ReadingResult.LATE_IGNORED);
    }

    @Test
    @DisplayName("늦은 계근: 덮어쓰지 않고 그 배차의 인계서마다 경고 행(from = to)만, 취소된 건은 뺀다")
    void late() {
        long m1 = f.manifest("IN_TRANSIT", 700), m2 = f.manifest("IN_TRANSIT", 300), cancelled = f.manifest("CANCELLED", 100);
        f.dispatch(f.vehicle, DAY, "CONFIRMED", m1, cancelled, m2);
        assertThat(receive("a", 11000, 10000)).isEqualTo(ReadingResult.MATCHED);
        assertThat(receive("b", 12000, 10000)).isEqualTo(ReadingResult.LATE_IGNORED);

        assertThat(net(m1)).isEqualByComparingTo("700.0");
        for (long m : List.of(m1, m2)) {
            assertThat(f.count("manifest_history", "manifest_id = ? AND kind = 'WARNING' AND from_status = 'RECEIVED' AND to_status = 'RECEIVED' AND memo = ?",
                    m, "늦게 온 계근 무시: messageId " + f.id("b"))).isEqualTo(1);
        }
        assertThat(f.history(cancelled, "WARNING")).isZero();
        assertThat(f.count("pending_reading", "processor_id = ?", f.processor)).isZero();
    }

    @Test
    @DisplayName("일부만 도착했으면 늦은 계근이 아니다: RECEIVED + 인수 전 → NO_CANDIDATE")
    void partlyArrived() {
        f.dispatch(f.vehicle, DAY, "CONFIRMED", f.manifest("RECEIVED", 100), f.manifest("ASSIGNED", 100));
        assertPending(receive("a", 11000, 10000), "a", "NO_CANDIDATE");
    }

    @Test
    @DisplayName("처리 완료된 인계서에 늦은 계근 경고가 남아도 정산 대상에는 한 번만 나온다")
    void warningDoesNotDuplicateSettlement() {
        long m = f.loaded(1000);
        receive("a", 11000, 10000);
        jdbc.update("UPDATE manifest SET status = 'PROCESSED' WHERE manifest_id = ?", m);
        jdbc.update("""
                INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at)
                SELECT ?, 'RECEIVED', 'PROCESSED', user_id, NOW(6) FROM `user` WHERE email = 'system-scale'""", m);
        em.clear(); // JDBC 로 바꾼 상태를 다시 읽게
        assertThat(receive("b", 11000, 10000)).isEqualTo(ReadingResult.LATE_IGNORED);
        assertThat(f.count("manifest_history", "manifest_id = ? AND to_status = 'PROCESSED'", m)).isEqualTo(2);

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        assertThat(settlementPort.findProcessed(today.minusDays(1).atStartOfDay(), today.plusDays(2).atStartOfDay(), m - 1, 10))
                .filteredOn(p -> p.id().equals(m)).hasSize(1);
    }

    private ReadingResult receive(String name, double gross, double tare) {
        return receiver.receive(f.topic(), f.body(f.id(name), gross, tare));
    }

    private BigDecimal net(long manifestId) {
        return jdbc.queryForObject("SELECT net_kg FROM weighing WHERE manifest_id = ?", BigDecimal.class, manifestId);
    }

    private void assertPending(ReadingResult result, String name, String reason) {
        assertThat(result).isEqualTo(ReadingResult.PENDING);
        assertThat(jdbc.queryForObject("SELECT reason FROM pending_reading WHERE message_id = ? AND status = 'PENDING'", String.class, f.id(name)))
                .isEqualTo(reason);
        assertThat(f.results(f.id(name))).containsExactly("PENDING");
    }
}

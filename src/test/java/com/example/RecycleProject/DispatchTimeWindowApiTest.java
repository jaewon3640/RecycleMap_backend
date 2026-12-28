package com.example.RecycleProject;

import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 시간창 (docs/w4-api-contract.md §4e, §4f). 각 테스트는 롤백된다.
 * 좌표는 DispatchApiTest 와 같다: 차고 (37.50, 127.00) → 배출 127.02 · 127.04 · 127.06 · 127.08 → 처리시설 127.10.
 * 이동 시간 (하버사인 × 1.3, 30km/h): 0.02° 경도 ≈ 2.29km ≈ 4.6분. 차고→e1 4.6분, 차고→e3 13.8분, 차고→e4 18.3분, e1↔e3 9.2분.
 * 핵심 장면 "빡빡한 둘": e1 [09:00, 09:10] · e3 [09:00, 09:15], 상차 15분이면 한 차로 둘 다는 불가능 (어느 순서든 두 번째가 늦는다).
 */
class DispatchTimeWindowApiTest extends BaseTest {

    private static final String DATE = "2027-03-02";

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private long transporterCo, processorCo, wasteTypeId;
    private long e1, e2, e3, e4;
    private long v1, v2;
    private String admin, transporter, emitter;

    @BeforeEach
    void setUp() {
        transporterCo = company("SYNTH-T-0001");
        wasteTypeId = jdbc.queryForObject("SELECT waste_type_id FROM waste_type WHERE code = '51-01'", Long.class);
        processorCo = insertCompany("시간창자원", "PROCESSOR", "TW-P-0001", 37.50, 127.10);
        e1 = insertCompany("시간창배출1", "EMITTER", "TW-E-0001", 37.50, 127.02);
        e2 = insertCompany("시간창배출2", "EMITTER", "TW-E-0002", 37.50, 127.04);
        e3 = insertCompany("시간창배출3", "EMITTER", "TW-E-0003", 37.50, 127.06);
        e4 = insertCompany("시간창배출4", "EMITTER", "TW-E-0004", 37.50, 127.08);
        v1 = insertVehicle("시간창1", 3000.0, "09:00", "18:00");
        v2 = insertVehicle("시간창2", 2000.0, "09:00", "18:00");

        admin = token("admin@recycle.com");
        transporter = token("transporter@recycle.com");
        emitter = token("emitter@recycle.com");
    }

    // ───────────────────────── 자동 배차 ─────────────────────────

    @Nested
    class Plan {

        @Test
        @DisplayName("정지점 시각: 출발 = 차량 shiftStart, 일찍 오면 open 까지 대기, eta = serviceStart, departure = serviceStart + 상차, processorArrival 채움, 차량 목록에 shift")
        void stopTimes() throws Exception {
            jdbc.update("UPDATE vehicle SET shift_start = '08:00:00', shift_end = '17:00:00' WHERE vehicle_id = ?", v1);
            long m = manifest(e1, 100.0, null, "10:00", "11:00", 15);

            perform(get("/api/vehicles"), transporter, null)
                    .andExpect(jsonPath("$[?(@.id == " + v1 + ")].shiftStart", contains("08:00")))
                    .andExpect(jsonPath("$[?(@.id == " + v1 + ")].shiftEnd", contains("17:00")))
                    .andExpect(jsonPath("$[?(@.id == " + v2 + ")].shiftStart", contains("09:00")));

            String body = perform(post("/api/dispatches/plan"), admin, planBody(null, v1))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dispatches", hasSize(1)))
                    .andExpect(jsonPath("$.unassigned", empty()))
                    .andReturn().getResponse().getContentAsString();
            String s = "$.dispatches[0].stops[0]";
            assertThat(longs(body, "$.dispatches[0].stops[*].manifestId")).containsExactly(m);
            // 08:00 출발 + 4.6분 → 08:05 도착, 10:00 까지 115분 대기
            assertThat((String) JsonPath.read(body, s + ".arrival")).startsWith(DATE + "T08:05");
            assertThat((String) JsonPath.read(body, s + ".serviceStart")).startsWith(DATE + "T10:00");
            assertThat((String) JsonPath.read(body, s + ".departure")).startsWith(DATE + "T10:15");
            assertThat((String) JsonPath.read(body, s + ".eta")).isEqualTo(JsonPath.read(body, s + ".serviceStart"));
            assertThat((Integer) JsonPath.read(body, s + ".waitMinutes")).isEqualTo(115);
            assertThat((String) JsonPath.read(body, s + ".window.open")).isEqualTo("10:00");
            assertThat((String) JsonPath.read(body, s + ".window.close")).isEqualTo("11:00");
            // 10:15 + e1→처리시설 18.3분 → 10:33
            assertThat((String) JsonPath.read(body, "$.dispatches[0].processorArrival")).startsWith(DATE + "T10:33");
            assertThat(((Number) JsonPath.read(body, "$.stats.waitMinutes")).longValue()).isEqualTo(115);

            // 조회도 같은 값 (저장된 시각)
            perform(get("/api/dispatches?date=" + DATE + "&vehicleId=" + v1), admin, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].stops[0].arrival").value(startsWith(DATE + "T08:05")))
                    .andExpect(jsonPath("$[0].stops[0].serviceStart").value(startsWith(DATE + "T10:00")))
                    .andExpect(jsonPath("$[0].stops[0].waitMinutes").value(115))
                    .andExpect(jsonPath("$[0].processorArrival").value(startsWith(DATE + "T10:33")));
        }

        @Test
        @DisplayName("시간 제약의 비용: 빡빡한 둘은 시간창이면 2대, 없으면 1대 (stats *WithoutTw), 모든 도착 ≤ close, unassignedCount 0")
        void costOfTimeWindows() throws Exception {
            long a = manifest(e1, 100.0, null, "09:00", "09:10", 15);
            long b = manifest(e3, 100.0, null, "09:00", "09:15", 15);

            String body = perform(post("/api/dispatches/plan"), admin, planBody(null, v1, v2))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.unassigned", empty()))
                    .andExpect(jsonPath("$.stats.vehicleCount").value(2))
                    .andExpect(jsonPath("$.stats.vehicleCountWithoutTw").value(1))
                    .andExpect(jsonPath("$.stats.unassignedCount").value(0))
                    .andExpect(jsonPath("$.stats.unassignedCountWithoutTw").value(0))
                    .andReturn().getResponse().getContentAsString();
            long total = ((Number) JsonPath.read(body, "$.stats.totalMeters")).longValue();
            long withoutTw = ((Number) JsonPath.read(body, "$.stats.totalMetersWithoutTw")).longValue();
            assertThat(withoutTw).isLessThan(total);
            assertThat(longs(body, "$.dispatches[*].stops[*].manifestId")).containsExactlyInAnyOrder(a, b);
            assertNoneLate(body);
        }

        @Test
        @DisplayName("timeWindows=false: 1차 방식으로 1대에 다 싣는다 (늦는 정지점이 생길 수 있다), 그 배차에 수동 배정하면 시간창 검사로 409 (§4f-6)")
        void withoutTimeWindowsThenManualIsChecked() throws Exception {
            long a = manifest(e1, 100.0, null, "09:00", "09:10", 15);
            long b = manifest(e3, 100.0, null, "09:00", "09:15", 15);

            String body = perform(post("/api/dispatches/plan"), admin, planBody(false, v1))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dispatches", hasSize(1)))
                    .andExpect(jsonPath("$.unassigned", empty()))
                    .andReturn().getResponse().getContentAsString();
            assertThat(longs(body, "$.dispatches[0].stops[*].manifestId")).containsExactlyInAnyOrder(a, b);
            // 저장된 시각은 실제 시간창 기준이라 두 번째 정지점은 close 보다 늦다
            String second = "$.dispatches[0].stops[1]";
            OffsetDateTime arrival = OffsetDateTime.parse(JsonPath.read(body, second + ".arrival"));
            String close = JsonPath.read(body, second + ".window.close");
            assertThat(arrival.toLocalTime().toString()).isGreaterThan(close);

            long id = ((Number) JsonPath.read(body, "$.dispatches[0].id")).longValue();
            long loose = manifest(e2, 100.0, null, null, null, null);
            expectCode(addStop(transporter, id, loose, null, 0), 409, "TIME_WINDOW_VIOLATION")
                    .andExpect(jsonPath("$.message").value(containsString("넣을 자리가 없습니다")));
            // 자리를 지정하면 이미 늦는 정지점이 메시지에 나온다
            expectCode(addStop(transporter, id, loose, 3, 0), 409, "TIME_WINDOW_VIOLATION")
                    .andExpect(jsonPath("$.message").value(containsString("seq 2")))
                    .andExpect(jsonPath("$.message").value(containsString("늦습니다")));
        }

        @Test
        @DisplayName("근무 종료: 처리시설 도착이 shiftEnd 를 넘으면 그 차량엔 못 싣고 미배정, stats.unassignedCount 1 · WithoutTw 0")
        void shiftEndLeavesUnassigned() throws Exception {
            jdbc.update("UPDATE vehicle SET shift_end = '09:30:00' WHERE vehicle_id = ?", v2);
            long m = manifest(e4, 100.0, null, null, null, 15); // 09:18 도착 → 09:33 출발 → 09:38 처리시설

            String body = perform(post("/api/dispatches/plan"), admin, planBody(null, v2))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.stats.unassignedCount").value(1))
                    .andExpect(jsonPath("$.stats.unassignedCountWithoutTw").value(0))
                    .andReturn().getResponse().getContentAsString();
            assertThat(longs(body, "$.unassigned")).containsExactly(m);
            assertThat(longs(body, "$.dispatches[*].stops[*].manifestId")).isEmpty();
        }

        @Test
        @DisplayName("pickupDate: 자동 배차와 미배정 목록(date 인자)은 null 이거나 운행 날짜와 같은 것만, date 없이 부르면 전부")
        void pickupDateFilter() throws Exception {
            long today = manifest(e1, 100.0, DATE, null, null, null);
            long tomorrow = manifest(e2, 100.0, "2027-03-03", null, null, null);
            long any = manifest(e3, 100.0, null, null, null, null);

            perform(get("/api/dispatches/unassigned?processorId=" + processorCo + "&date=" + DATE), admin, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].id", containsInAnyOrder((int) today, (int) any)))
                    .andExpect(jsonPath("$[?(@.id == " + today + ")].pickupDate", contains(DATE)));
            perform(get("/api/dispatches/unassigned?processorId=" + processorCo), admin, null)
                    .andExpect(jsonPath("$[*].id", containsInAnyOrder((int) today, (int) tomorrow, (int) any)));

            String body = perform(post("/api/dispatches/plan"), admin, planBody(null, v1))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            Set<Long> covered = new HashSet<>(longs(body, "$.dispatches[*].stops[*].manifestId"));
            covered.addAll(longs(body, "$.unassigned"));
            assertThat(covered).containsExactlyInAnyOrder(today, any);
            assertThat(jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, tomorrow))
                    .isEqualTo("REQUESTED");
        }
    }

    // ───────────────────────── 수동 배정 ─────────────────────────

    @Nested
    class Manual {

        @Test
        @DisplayName("빈 배차 processorArrival = null, 정지점을 넣으면 채워지고 다 빼면 다시 null (§4f-4)")
        void processorArrivalNullWhenEmpty() throws Exception {
            String created = perform(post("/api/dispatches"), transporter, createBody(v1))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.processorArrival").value(nullValue()))
                    .andReturn().getResponse().getContentAsString();
            long d = ((Number) JsonPath.read(created, "$.id")).longValue();
            long m = manifest(e1, 100.0, null, null, null, 15);

            addStop(transporter, d, m, null, 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.processorArrival").value(startsWith(DATE + "T09:")))
                    .andExpect(jsonPath("$.stops[0].arrival").value(startsWith(DATE + "T09:05")))
                    .andExpect(jsonPath("$.stops[0].waitMinutes").value(0));
            perform(delete("/api/dispatches/" + d + "/stops/" + m + "?version=1"), transporter, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops", empty()))
                    .andExpect(jsonPath("$.processorArrival").value(nullValue()));
            perform(get("/api/dispatches?date=" + DATE + "&vehicleId=" + v1), admin, null)
                    .andExpect(jsonPath("$[0].processorArrival").value(nullValue()));
        }

        @Test
        @DisplayName("409 TIME_WINDOW_VIOLATION: seq 를 주면 어느 정지점이 몇 분 늦는지, seq 없이 끼울 곳이 없어도 409, 시간창을 지키는 자리는 통과")
        void timeWindowViolation() throws Exception {
            long d = createDispatch(v1);
            long a = manifest(e1, 100.0, null, "09:00", "09:10", 15);
            long b = manifest(e3, 100.0, null, "09:00", "09:15", 15);
            addStop(transporter, d, a, null, 0).andExpect(status().isOk());

            // b 를 맨 앞에: 09:14 b 도착 → 09:29 출발 → 09:38 a 도착, a 의 마감 09:10 보다 28분 남짓(올림 29) 늦다
            expectCode(addStop(transporter, d, b, 1, 1), 409, "TIME_WINDOW_VIOLATION")
                    .andExpect(jsonPath("$.message").value(allOf(
                            containsString("seq 2 (인계서 " + a + ")"), containsString("마감 09:10"),
                            matchesPattern(".*보다 2[89]분 늦습니다.*"))));
            // 뒤에 두어도 b 가 늦으니 cheapest insertion 도 끼울 곳이 없다
            expectCode(addStop(transporter, d, b, null, 1), 409, "TIME_WINDOW_VIOLATION");
            expectCode(addStop(transporter, d, b, 2, 1), 409, "TIME_WINDOW_VIOLATION")
                    .andExpect(jsonPath("$.message").value(containsString("seq 2 (인계서 " + b + ")")));

            // 시간창이 넉넉한 건은 통과하고, 늦지 않는 자리 (a 뒤) 로 간다
            long c = manifest(e2, 100.0, null, "09:00", "12:00", 15);
            addStop(transporter, d, c, null, 1).andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops[*].manifestId", contains((int) a, (int) c)))
                    .andExpect(jsonPath("$.version").value(2));
            // 맨 앞에 두면 a 가 늦는다
            long c2 = manifest(e2, 100.0, null, "09:00", "12:00", 15);
            expectCode(addStop(transporter, d, c2, 1, 2), 409, "TIME_WINDOW_VIOLATION");
        }

        @Test
        @DisplayName("409 TIME_WINDOW_VIOLATION (근무 종료): 처리시설 도착이 shiftEnd 를 넘으면 메시지에 근무 종료")
        void shiftEndViolation() throws Exception {
            jdbc.update("UPDATE vehicle SET shift_end = '09:30:00' WHERE vehicle_id = ?", v2);
            long d = createDispatch(v2);
            long m = manifest(e4, 100.0, null, null, null, 15);
            expectCode(addStop(transporter, d, m, null, 0), 409, "TIME_WINDOW_VIOLATION")
                    .andExpect(jsonPath("$.message").value(containsString("넣을 자리가 없습니다")));
            expectCode(addStop(transporter, d, m, 1, 0), 409, "TIME_WINDOW_VIOLATION")
                    .andExpect(jsonPath("$.message").value(allOf(containsString("처리시설 도착"),
                            containsString("근무 종료 09:30"), containsString("늦습니다"))));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM route_stop WHERE dispatch_id = ?", Integer.class, d)).isZero();
        }

        @Test
        @DisplayName("409 순서 (§4f-8): CAPACITY_EXCEEDED 가 TIME_WINDOW_VIOLATION 보다 먼저, TIME_WINDOW_VIOLATION 이 CONCURRENT_MODIFICATION 보다 먼저")
        void conflictOrder() throws Exception {
            long d = createDispatch(v2); // 2000kg
            long a = manifest(e1, 100.0, null, "09:00", "09:10", 15);
            addStop(transporter, d, a, null, 0).andExpect(status().isOk());

            long heavyAndLate = manifest(e3, 2500.0, null, "09:00", "09:15", 15);
            expectCode(addStop(transporter, d, heavyAndLate, null, 1), 409, "CAPACITY_EXCEEDED");
            long late = manifest(e3, 100.0, null, "09:00", "09:15", 15);
            expectCode(addStop(transporter, d, late, null, 0), 409, "TIME_WINDOW_VIOLATION"); // version 도 틀렸다
            long fine = manifest(e2, 100.0, null, null, null, 15);
            expectCode(addStop(transporter, d, fine, null, 0), 409, "CONCURRENT_MODIFICATION");
        }

        @Test
        @DisplayName("400 (§4f-7): 인계서 pickupDate 가 배차 date 와 다르면 INVALID_INPUT, 같거나 null 이면 통과")
        void pickupDateMismatch() throws Exception {
            long d = createDispatch(v1);
            long tomorrow = manifest(e1, 100.0, "2027-03-03", null, null, null);
            long today = manifest(e2, 100.0, DATE, null, null, null);
            long any = manifest(e3, 100.0, null, null, null, null);

            expectCode(addStop(transporter, d, tomorrow, null, 0), 400, "INVALID_INPUT");
            addStop(transporter, d, today, null, 0).andExpect(status().isOk());
            addStop(transporter, d, any, null, 1).andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops", hasSize(2)));
        }
    }

    // ───────────────────────── 인계서 생성 ─────────────────────────

    @Nested
    class ManifestCreate {

        private long emitterCo, syntheticProcessor;

        @BeforeEach
        void defaults() {
            emitterCo = company("SYNTH-E-0001");
            syntheticProcessor = company("SYNTH-P-0001");
            jdbc.update("""
                    UPDATE company SET default_window_open = '10:00:00', default_window_close = '16:00:00',
                           default_service_minutes = 20 WHERE company_id = ?""", emitterCo);
        }

        @Test
        @DisplayName("수거 조건: 안 주면 회사 기본값, 한쪽만 주면 빈 쪽을 기본값으로, 응답 · 상세 · 미배정 목록에 실제 값, 지난 pickupDate 허용")
        void defaultsApplied() throws Exception {
            long id = create(null).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.pickupDate").value(nullValue()))
                    .andExpect(jsonPath("$.window.open").value("10:00"))
                    .andExpect(jsonPath("$.window.close").value("16:00"))
                    .andExpect(jsonPath("$.serviceMinutes").value(20))
                    .andReturn().getResponse().getContentAsString().transform(DispatchTimeWindowApiTest::id);
            perform(get("/api/manifests/" + id), emitter, null)
                    .andExpect(jsonPath("$.window.open").value("10:00"))
                    .andExpect(jsonPath("$.serviceMinutes").value(20));
            // DB 에는 비워 둔다 (회사 기본값이 바뀌면 따라간다)
            assertThat(jdbc.queryForObject("SELECT window_open IS NULL AND service_minutes IS NULL FROM manifest WHERE manifest_id = ?",
                    Boolean.class, id)).isTrue();

            long oneSided = create("\"windowOpen\":\"13:00\"").andExpect(status().isCreated())
                    .andExpect(jsonPath("$.window.open").value("13:00"))
                    .andExpect(jsonPath("$.window.close").value("16:00"))
                    .andReturn().getResponse().getContentAsString().transform(DispatchTimeWindowApiTest::id);
            create("\"windowClose\":\"11:30\"").andExpect(status().isCreated())
                    .andExpect(jsonPath("$.window.open").value("10:00"))
                    .andExpect(jsonPath("$.window.close").value("11:30"));
            create("\"pickupDate\":\"2020-01-01\",\"windowOpen\":\"07:00\",\"windowClose\":\"08:00\",\"serviceMinutes\":1")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.pickupDate").value("2020-01-01"))
                    .andExpect(jsonPath("$.window.open").value("07:00"))
                    .andExpect(jsonPath("$.serviceMinutes").value(1));

            perform(get("/api/dispatches/unassigned?processorId=" + syntheticProcessor), admin, null)
                    .andExpect(jsonPath("$[?(@.id == " + oneSided + ")].window.open", contains("13:00")))
                    .andExpect(jsonPath("$[?(@.id == " + oneSided + ")].window.close", contains("16:00")))
                    .andExpect(jsonPath("$[?(@.id == " + oneSided + ")].serviceMinutes", contains(20)));
        }

        @Test
        @DisplayName("400: 채운 결과 open ≥ close (한쪽만 줘서 생긴 것 포함), serviceMinutes 0 · 음수 · 소수")
        void rejected() throws Exception {
            expectCode(create("\"windowOpen\":\"12:00\",\"windowClose\":\"12:00\""), 400, "INVALID_INPUT");
            expectCode(create("\"windowOpen\":\"13:00\",\"windowClose\":\"12:00\""), 400, "INVALID_INPUT");
            expectCode(create("\"windowClose\":\"09:30\""), 400, "INVALID_INPUT"); // 기본 open 10:00 ≥ 09:30
            expectCode(create("\"windowOpen\":\"16:00\""), 400, "INVALID_INPUT");  // 16:00 ≥ 기본 close 16:00
            expectCode(create("\"serviceMinutes\":0"), 400, "INVALID_INPUT");
            expectCode(create("\"serviceMinutes\":-1"), 400, "INVALID_INPUT");
            expectCode(create("\"serviceMinutes\":1.5"), 400, "INVALID_INPUT");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM manifest WHERE emitter_id = ? AND memo = 'tw-test'",
                    Integer.class, emitterCo)).isZero();
        }

        private ResultActions create(String extra) throws Exception {
            String body = "{\"wasteTypeId\":" + wasteTypeId + ",\"declaredKg\":100.0,\"processorId\":" + syntheticProcessor
                    + ",\"memo\":\"tw-test\"" + (extra == null ? "" : "," + extra) + "}";
            return perform(post("/api/manifests"), emitter, body);
        }
    }

    // ───────────────────────── helpers ─────────────────────────

    private static void assertNoneLate(String body) {
        List<String> arrivals = JsonPath.read(body, "$.dispatches[*].stops[*].arrival");
        List<String> closes = JsonPath.read(body, "$.dispatches[*].stops[*].window.close");
        List<String> starts = JsonPath.read(body, "$.dispatches[*].stops[*].serviceStart");
        List<String> opens = JsonPath.read(body, "$.dispatches[*].stops[*].window.open");
        for (int i = 0; i < arrivals.size(); i++) {
            assertThat(OffsetDateTime.parse(arrivals.get(i)).toLocalTime().toString()).isLessThanOrEqualTo(closes.get(i));
            assertThat(OffsetDateTime.parse(starts.get(i)).toLocalTime().toString()).isGreaterThanOrEqualTo(opens.get(i));
        }
    }

    private static long id(String json) {
        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    private long createDispatch(long vehicleId) throws Exception {
        return id(perform(post("/api/dispatches"), transporter, createBody(vehicleId))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private ResultActions addStop(String token, long dispatchId, long manifestId, Integer seq, long version) throws Exception {
        return perform(post("/api/dispatches/" + dispatchId + "/stops"), token,
                "{\"manifestId\":" + manifestId + ",\"seq\":" + seq + ",\"version\":" + version + "}");
    }

    private String createBody(long vehicleId) {
        return "{\"date\":\"" + DATE + "\",\"vehicleId\":" + vehicleId + ",\"processorId\":" + processorCo + "}";
    }

    private String planBody(Boolean timeWindows, Long... vehicleIds) {
        List<String> ids = new ArrayList<>();
        for (Long id : vehicleIds) ids.add(String.valueOf(id));
        return "{\"date\":\"" + DATE + "\",\"processorId\":" + processorCo + ",\"vehicleIds\":[" + String.join(",", ids) + "]"
                + (timeWindows == null ? "" : ",\"timeWindows\":" + timeWindows) + "}";
    }

    private static List<Long> longs(String json, String path) {
        List<Number> raw = JsonPath.read(json, path);
        return raw.stream().map(Number::longValue).toList();
    }

    private long manifest(long emitterId, double kg, String pickupDate, String open, String close, Integer service) {
        jdbc.update("""
                INSERT INTO manifest (emitter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at,
                                      pickup_date, window_open, window_close, service_minutes)
                VALUES (?, ?, ?, ?, 'REQUESTED', 0, NOW(6), NOW(6), ?, ?, ?, ?)""",
                emitterId, processorCo, wasteTypeId, kg, pickupDate, open, close, service);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertCompany(String name, String role, String bizNo, double lat, double lng) {
        jdbc.update("INSERT INTO company (name, role, biz_no, lat, lng, district, source) VALUES (?, ?, ?, ?, ?, '테스트구', 'SYNTH')",
                name, role, bizNo, lat, lng);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertVehicle(String plate, double capacityKg, String shiftStart, String shiftEnd) {
        jdbc.update("""
                INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng, shift_start, shift_end)
                VALUES (?, ?, ?, 37.50, 127.00, ?, ?)""", transporterCo, plate, capacityKg, shiftStart, shiftEnd);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(request);
    }

    private static ResultActions expectCode(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private long company(String bizNo) {
        return jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = ?", Long.class, bizNo);
    }

    private String token(String email) {
        var user = userRepository.findByEmail(email).orElseThrow();
        return jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }
}

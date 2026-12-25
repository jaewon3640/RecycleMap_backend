package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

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
 * 배차 API (docs/w4-api-contract.md §4, §4b, §4c). 각 테스트는 롤백된다.
 * 시드와 섞이지 않게 처리 회사 · 배출 회사 · 차량 · 인계서를 테스트 안에서 만든다 (운반 회사 · 계정은 W3 시드).
 * 좌표: 차고 (37.50, 127.00) → 배출 회사들이 동쪽으로 127.02 ~ 127.08 → 처리시설 (37.50, 127.10). 한 줄이라 최적 순서가 분명하다.
 * 토큰은 로그인 API 대신 직접 만든다 (ManifestApiTest 와 같은 방식).
 */
class DispatchApiTest extends BaseTest {

    private static final String DATE = "2027-03-02";

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;

    private long transporterCo, otherTransporterCo, processorCo, otherProcessorCo, wasteTypeId;
    private long e1, e2, e3, e4;     // 배출 회사 (동쪽으로 갈수록 처리시설에 가깝다)
    private long v1, v2, vOther;     // v1 3000kg · v2 2000kg (그린운수), vOther 5000kg (한강물류)
    private String admin, transporter, otherTransporter, emitter, processor;

    @BeforeEach
    void setUp() {
        transporterCo = company("SYNTH-T-0001");
        otherTransporterCo = company("SYNTH-T-0002");
        wasteTypeId = jdbc.queryForObject("SELECT waste_type_id FROM waste_type WHERE code = '51-01'", Long.class);
        processorCo = insertCompany("테스트자원", "PROCESSOR", "TEST-P-0001", 37.50, 127.10);
        otherProcessorCo = insertCompany("다른자원", "PROCESSOR", "TEST-P-0002", 37.60, 126.90);
        e1 = insertCompany("테스트배출1", "EMITTER", "TEST-E-0001", 37.50, 127.02);
        e2 = insertCompany("테스트배출2", "EMITTER", "TEST-E-0002", 37.50, 127.04);
        e3 = insertCompany("테스트배출3", "EMITTER", "TEST-E-0003", 37.50, 127.06);
        e4 = insertCompany("테스트배출4", "EMITTER", "TEST-E-0004", 37.50, 127.08);
        v1 = insertVehicle(transporterCo, "테스트1", 3000.0, 37.50, 127.00);
        v2 = insertVehicle(transporterCo, "테스트2", 2000.0, 37.50, 127.00);
        vOther = insertVehicle(otherTransporterCo, "테스트3", 5000.0, 37.55, 126.95);

        admin = token("admin@recycle.com");
        transporter = token("transporter@recycle.com");
        emitter = token("emitter@recycle.com");
        processor = token("processor@recycle.com");
        otherTransporter = token(staff("other-transporter@test.com", Role.TRANSPORTER_STAFF, otherTransporterCo));
    }

    // ───────────────────────── 차량 ─────────────────────────

    @Test
    @DisplayName("차량 목록: 운반자는 자기 회사 차량만, 다른 회사 transporterId 는 403, 관리자는 전체 · 회사별, 그 외 역할 403, 토큰 없으면 401")
    void vehicles() throws Exception {
        perform(get("/api/vehicles"), transporter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].transporter.id", everyItem(is((int) transporterCo))))
                .andExpect(jsonPath("$[*].id", hasItems((int) v1, (int) v2)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) vOther))))
                .andExpect(jsonPath("$[?(@.id == " + v1 + ")].plate", contains("테스트1")))
                .andExpect(jsonPath("$[?(@.id == " + v1 + ")].capacityKg", contains(3000.0)))
                .andExpect(jsonPath("$[?(@.id == " + v1 + ")].transporter.name", contains("그린운수")))
                .andExpect(jsonPath("$[?(@.id == " + v1 + ")].depot.lat", contains(37.50)))
                .andExpect(jsonPath("$[?(@.id == " + v1 + ")].depot.lng", contains(127.00)));
        perform(get("/api/vehicles?transporterId=" + transporterCo), transporter, null).andExpect(status().isOk());
        expectCode(perform(get("/api/vehicles?transporterId=" + otherTransporterCo), transporter, null), 403, "ACCESS_DENIED");

        perform(get("/api/vehicles"), admin, null)
                .andExpect(jsonPath("$[*].id", hasItems((int) v1, (int) v2, (int) vOther)));
        perform(get("/api/vehicles?transporterId=" + otherTransporterCo), admin, null)
                .andExpect(jsonPath("$[*].transporter.id", everyItem(is((int) otherTransporterCo))))
                .andExpect(jsonPath("$[*].id", hasItem((int) vOther)));

        expectCode(perform(get("/api/vehicles"), emitter, null), 403, "ACCESS_DENIED");
        expectCode(perform(get("/api/vehicles"), processor, null), 403, "ACCESS_DENIED");
        mockMvc.perform(get("/api/vehicles")).andExpect(status().isUnauthorized());
    }

    // ───────────────────────── 자동 배차 ─────────────────────────

    @Nested
    class Plan {

        @Test
        @DisplayName("자동 배차: 용량 준수, 다 못 실으면 unassigned 로 200, 경로 = 차고→정지점→처리시설, stats 합계 일치, LS 후 ≤ Savings")
        void planWithUnassigned() throws Exception {
            List<Long> all = new ArrayList<>();
            for (long e : List.of(e1, e2, e3, e4, e1, e2, e3, e4)) all.add(manifest(e, processorCo, 700.0)); // 5600kg > 5000kg

            String body = perform(post("/api/dispatches/plan"), admin, planBody(processorCo, v1, v2))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.date").value(DATE))
                    .andExpect(jsonPath("$.dispatches", hasSize(2)))
                    .andExpect(jsonPath("$.dispatches[*].status", everyItem(is("PLANNED"))))
                    .andExpect(jsonPath("$.dispatches[*].version", everyItem(is(0))))
                    .andExpect(jsonPath("$.dispatches[*].processor.id", everyItem(is((int) processorCo))))
                    .andExpect(jsonPath("$.dispatches[*].processor.name", everyItem(is("테스트자원"))))
                    .andExpect(jsonPath("$.dispatches[*].processor.lat", everyItem(is(37.50))))
                    .andExpect(jsonPath("$.dispatches[*].vehicle.depot.lng", everyItem(is(127.00))))
                    .andExpect(jsonPath("$.dispatches[*].vehicle.transporter.name", everyItem(is("그린운수"))))
                    .andExpect(jsonPath("$.unassigned", hasSize(2))) // v1: 700×4 = 2800, v2: 700×2 = 1400
                    .andExpect(jsonPath("$.stats.vehicleCount").value(2))
                    .andExpect(jsonPath("$.stats.elapsedMs").isNumber())
                    .andReturn().getResponse().getContentAsString();

            Set<Long> covered = new HashSet<>(longs(body, "$.unassigned"));
            long sumMeters = 0;
            for (int d = 0; d < 2; d++) {
                String p = "$.dispatches[" + d + "]";
                double assigned = ((Number) JsonPath.read(body, p + ".assignedKg")).doubleValue();
                double capacity = ((Number) JsonPath.read(body, p + ".vehicle.capacityKg")).doubleValue();
                assertThat(assigned).isLessThanOrEqualTo(capacity);
                List<Long> stops = longs(body, p + ".stops[*].manifestId");
                assertThat(assigned).isEqualTo(700.0 * stops.size());
                covered.addAll(stops);
                List<Integer> seqs = JsonPath.read(body, p + ".stops[*].seq");
                assertThat(seqs).isEqualTo(java.util.stream.IntStream.rangeClosed(1, seqs.size()).boxed().toList());
                List<String> etas = JsonPath.read(body, p + ".stops[*].eta");
                assertThat(etas).allMatch(t -> t.startsWith(DATE + "T") && t.endsWith("+09:00")).isSorted();
                // 한 줄 위의 지점들이라 차고에서 처리시설 쪽(동쪽)으로 가는 순서여야 한다
                List<Double> lngs = JsonPath.read(body, p + ".stops[*].lng");
                assertThat(lngs).isSorted();
                sumMeters += ((Number) JsonPath.read(body, p + ".totalMeters")).longValue();
            }
            assertThat(covered).containsExactlyInAnyOrderElementsOf(all);
            long total = ((Number) JsonPath.read(body, "$.stats.totalMeters")).longValue();
            long savingsOnly = ((Number) JsonPath.read(body, "$.stats.savingsOnlyMeters")).longValue();
            assertThat(total).isEqualTo(sumMeters);
            assertThat(total).isLessThanOrEqualTo(savingsOnly);
        }

        @Test
        @DisplayName("다시 짜기: 같은 날짜 · 차량의 PLANNED 는 지우고 새로 짜고, CONFIRMED 차량과 그 인계서는 건드리지 않는다")
        void replan() throws Exception {
            long m1 = manifest(e1, processorCo, 1000.0);
            long m2 = manifest(e3, processorCo, 1000.0);
            String first = perform(post("/api/dispatches/plan"), admin, planBody(processorCo, v1, v2))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            List<Long> firstIds = longs(first, "$.dispatches[*].id");

            // 한 배차를 확정
            long confirmedId = firstIds.get(0);
            List<Long> confirmedStops = longs(first, "$.dispatches[0].stops[*].manifestId");
            perform(post("/api/dispatches/" + confirmedId + "/confirm"), admin, "{\"version\":0}").andExpect(status().isOk());
            long confirmedVehicle = ((Number) JsonPath.read(first, "$.dispatches[0].vehicle.id")).longValue();

            long m3 = manifest(e2, processorCo, 500.0);
            String second = perform(post("/api/dispatches/plan"), admin, planBody(processorCo, v1, v2))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dispatches[*].vehicle.id", not(hasItem((int) confirmedVehicle))))
                    .andExpect(jsonPath("$.unassigned", empty()))
                    .andReturn().getResponse().getContentAsString();
            List<Long> planned = longs(second, "$.dispatches[*].stops[*].manifestId");
            Set<Long> expected = new HashSet<>(List.of(m1, m2, m3));
            confirmedStops.forEach(expected::remove);
            assertThat(planned).containsExactlyInAnyOrderElementsOf(expected);

            // 이전 PLANNED 배차는 지워졌고, 확정 배차는 남아 있다
            for (Long id : firstIds.subList(1, firstIds.size())) {
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dispatch WHERE dispatch_id = ?", Integer.class, id)).isZero();
            }
            assertThat(jdbc.queryForObject("SELECT status FROM dispatch WHERE dispatch_id = ?", String.class, confirmedId))
                    .isEqualTo("CONFIRMED");
        }

        @Test
        @DisplayName("자동 배차 오류: 404 VEHICLE_NOT_FOUND → 403(관리자 아님) → 400 → 409 NOTHING_TO_DISPATCH")
        void planErrors() throws Exception {
            manifest(e1, processorCo, 100.0);
            expectCode(perform(post("/api/dispatches/plan"), transporter, planBody(processorCo, 999_999L)), 404, "VEHICLE_NOT_FOUND");
            expectCode(perform(post("/api/dispatches/plan"), transporter, planBody(processorCo, v1)), 403, "ACCESS_DENIED");
            expectCode(perform(post("/api/dispatches/plan"), transporter, "{\"processorId\":" + processorCo + "}"), 403, "ACCESS_DENIED");
            expectCode(perform(post("/api/dispatches/plan"), admin, "{\"processorId\":" + processorCo + ",\"vehicleIds\":[" + v1 + "]}"),
                    400, "INVALID_INPUT"); // date 누락
            expectCode(perform(post("/api/dispatches/plan"), admin, planBody(transporterCo, v1)), 400, "INVALID_INPUT"); // 처리 회사 아님
            expectCode(perform(post("/api/dispatches/plan"), admin,
                    "{\"date\":\"" + DATE + "\",\"processorId\":" + processorCo + ",\"vehicleIds\":[]}"), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches/plan"), admin, "{\"date\":\"28-12-2026\"}"), 400, "MALFORMED_REQUEST");
            expectCode(perform(post("/api/dispatches/plan"), admin, planBody(otherProcessorCo, v1)), 409, "NOTHING_TO_DISPATCH");
            mockMvc.perform(post("/api/dispatches/plan").contentType(MediaType.APPLICATION_JSON).content(planBody(processorCo, v1)))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ───────────────────────── 조회 ─────────────────────────

    @Test
    @DisplayName("배차 목록: 관리자는 전체, 운반자는 자기 회사 차량만, 다른 회사 vehicleId 는 403, 없는 차량 404, 날짜 없거나 틀리면 400")
    void list() throws Exception {
        long mine = createDispatch(admin, v1, processorCo);
        long theirs = createDispatch(admin, vOther, processorCo);

        perform(get("/api/dispatches?date=" + DATE), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItems((int) mine, (int) theirs)));
        perform(get("/api/dispatches?date=" + DATE), transporter, null)
                .andExpect(jsonPath("$[*].id", hasItem((int) mine)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) theirs))));
        perform(get("/api/dispatches?date=" + DATE + "&vehicleId=" + v1), transporter, null)
                .andExpect(jsonPath("$[*].id", contains((int) mine)))
                .andExpect(jsonPath("$[0].vehicle.plate").value("테스트1"))
                .andExpect(jsonPath("$[0].vehicle.depot.lat").value(37.50))
                .andExpect(jsonPath("$[0].stops", empty()));
        perform(get("/api/dispatches?date=2027-03-03"), admin, null).andExpect(jsonPath("$[*].id", not(hasItem((int) mine))));

        expectCode(perform(get("/api/dispatches?date=" + DATE + "&vehicleId=" + vOther), transporter, null), 403, "ACCESS_DENIED");
        expectCode(perform(get("/api/dispatches?date=" + DATE + "&vehicleId=999999"), transporter, null), 404, "VEHICLE_NOT_FOUND");
        expectCode(perform(get("/api/dispatches?date=" + DATE), emitter, null), 403, "ACCESS_DENIED");
        expectCode(perform(get("/api/dispatches"), admin, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/dispatches?date=2027-13-40"), admin, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/dispatches"), emitter, null), 403, "ACCESS_DENIED"); // 403 이 400 보다 먼저
    }

    @Test
    @DisplayName("미배정 목록: REQUESTED 이면서 배차에 없는 것만 (W3 ManifestSummary), processorId 선택, 관리자 · 운반자만")
    void unassigned() throws Exception {
        long a = manifest(e1, processorCo, 300.0);
        long b = manifest(e2, processorCo, 300.0);
        long c = manifest(e3, otherProcessorCo, 300.0);
        long cancelled = manifest(e4, processorCo, 300.0);
        cancel(cancelled);
        long d = createDispatch(transporter, v1, processorCo);
        addStop(transporter, d, b, null, 0).andExpect(status().isOk());

        perform(get("/api/dispatches/unassigned?processorId=" + processorCo), transporter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains((int) a)))
                .andExpect(jsonPath("$[0].status").value("REQUESTED"))
                .andExpect(jsonPath("$[0].emitter.name").value("테스트배출1"))
                .andExpect(jsonPath("$[0].processor.id").value(processorCo))
                .andExpect(jsonPath("$[0].wasteType.code").value("51-01"))
                .andExpect(jsonPath("$[0].transporter").value(nullValue()))
                .andExpect(jsonPath("$[0].declaredKg").value(300.0))
                .andExpect(jsonPath("$[0].version").doesNotExist());
        perform(get("/api/dispatches/unassigned"), admin, null)
                .andExpect(jsonPath("$[*].id", hasItems((int) a, (int) c)))
                .andExpect(jsonPath("$[*].id", not(hasItems((int) b))))
                .andExpect(jsonPath("$[*].id", not(hasItems((int) cancelled))))
                .andExpect(jsonPath("$[*].status", everyItem(is("REQUESTED"))));
        expectCode(perform(get("/api/dispatches/unassigned"), emitter, null), 403, "ACCESS_DENIED");
        expectCode(perform(get("/api/dispatches/unassigned"), processor, null), 403, "ACCESS_DENIED");
    }

    // ───────────────────────── 빈 배차 · 수동 배정 ─────────────────────────

    @Nested
    class Manual {

        @Test
        @DisplayName("빈 배차: 201 PLANNED · stops 비어 있음, 같은 날짜 · 차량이면 409 ALREADY_DISPATCHED, 404 → 403 → 400 순서")
        void create() throws Exception {
            perform(post("/api/dispatches"), transporter, createBody(v1, processorCo))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("PLANNED"))
                    .andExpect(jsonPath("$.date").value(DATE))
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.stops", empty()))
                    .andExpect(jsonPath("$.assignedKg").value(0.0))
                    .andExpect(jsonPath("$.totalMeters").value(0))
                    .andExpect(jsonPath("$.vehicle.id").value(v1))
                    .andExpect(jsonPath("$.vehicle.capacityKg").value(3000.0))
                    .andExpect(jsonPath("$.vehicle.depot.lng").value(127.00))
                    .andExpect(jsonPath("$.processor.name").value("테스트자원"));
            expectCode(perform(post("/api/dispatches"), admin, createBody(v1, processorCo)), 409, "ALREADY_DISPATCHED");

            expectCode(perform(post("/api/dispatches"), transporter, createBody(999_999L, processorCo)), 404, "VEHICLE_NOT_FOUND");
            expectCode(perform(post("/api/dispatches"), transporter, createBody(vOther, processorCo)), 403, "ACCESS_DENIED");
            expectCode(perform(post("/api/dispatches"), emitter, createBody(v2, processorCo)), 403, "ACCESS_DENIED");
            expectCode(perform(post("/api/dispatches"), transporter, createBody(v2, transporterCo)), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches"), transporter, "{\"vehicleId\":" + v2 + ",\"processorId\":" + processorCo + "}"),
                    400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches"), transporter, "{\"date\":\"" + DATE + "\",\"processorId\":" + processorCo + "}"),
                    400, "INVALID_INPUT");
            perform(post("/api/dispatches"), admin, createBody(vOther, processorCo)).andExpect(status().isCreated());
        }

        @Test
        @DisplayName("수동 배정: seq null 이면 cheapest insertion, seq 를 주면 그 자리, 정지점 빼면 seq 다시 매김 · 적재량 · 거리 갱신, version 증가")
        void addAndRemove() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long a = manifest(e1, processorCo, 500.0); // 127.02
            long c = manifest(e3, processorCo, 400.0); // 127.06
            long b = manifest(e2, processorCo, 300.0); // 127.04 → a 와 c 사이가 가장 싸다
            long z = manifest(e4, processorCo, 200.0); // 127.08

            addStop(transporter, d, a, null, 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1))
                    .andExpect(jsonPath("$.stops[0].seq").value(1))
                    .andExpect(jsonPath("$.stops[0].emitter.name").value("테스트배출1"))
                    .andExpect(jsonPath("$.stops[0].lat").value(37.50))
                    .andExpect(jsonPath("$.stops[0].lng").value(127.02))
                    .andExpect(jsonPath("$.stops[0].declaredKg").value(500.0))
                    .andExpect(jsonPath("$.stops[0].eta").value(startsWith(DATE + "T09:")));
            addStop(transporter, d, c, null, 1).andExpect(status().isOk());
            String body = addStop(transporter, d, b, null, 2).andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops[*].manifestId", contains((int) a, (int) b, (int) c)))
                    .andExpect(jsonPath("$.stops[*].seq", contains(1, 2, 3)))
                    .andExpect(jsonPath("$.assignedKg").value(1200.0))
                    .andExpect(jsonPath("$.version").value(3))
                    .andReturn().getResponse().getContentAsString();
            long threeStops = ((Number) JsonPath.read(body, "$.totalMeters")).longValue();

            // seq 를 주면 cheapest 가 아니라 그 자리 (맨 앞)
            addStop(admin, d, z, 1, 3).andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops[*].manifestId", contains((int) z, (int) a, (int) b, (int) c)))
                    .andExpect(jsonPath("$.totalMeters").value(greaterThan((int) threeStops)));

            perform(delete("/api/dispatches/" + d + "/stops/" + z + "?version=4"), transporter, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops[*].manifestId", contains((int) a, (int) b, (int) c)))
                    .andExpect(jsonPath("$.totalMeters").value((int) threeStops));
            perform(delete("/api/dispatches/" + d + "/stops/" + b + "?version=5"), transporter, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops[*].manifestId", contains((int) a, (int) c)))
                    .andExpect(jsonPath("$.stops[*].seq", contains(1, 2)))
                    .andExpect(jsonPath("$.assignedKg").value(900.0))
                    .andExpect(jsonPath("$.version").value(6));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM route_stop WHERE dispatch_id = ?", Integer.class, d)).isEqualTo(2);
            // 뺀 인계서는 다시 미배정
            perform(get("/api/dispatches/unassigned?processorId=" + processorCo), admin, null)
                    .andExpect(jsonPath("$[*].id", hasItems((int) b, (int) z)));
        }

        @Test
        @DisplayName("수동 배정 409: CAPACITY_EXCEEDED · ALREADY_DISPATCHED · ILLEGAL_TRANSITION(REQUESTED 아님) · CONCURRENT_MODIFICATION(version)")
        void addConflicts() throws Exception {
            long d = createDispatch(transporter, v2, processorCo); // 2000kg
            long big = manifest(e1, processorCo, 1500.0);
            long more = manifest(e2, processorCo, 600.0);
            addStop(transporter, d, big, null, 0).andExpect(status().isOk());
            expectCode(addStop(transporter, d, more, null, 1), 409, "CAPACITY_EXCEEDED");

            long other = createDispatch(admin, v1, processorCo);
            expectCode(addStop(admin, other, big, null, 0), 409, "ALREADY_DISPATCHED"); // 이미 d 에 있음
            expectCode(addStop(transporter, d, big, null, 1), 409, "ALREADY_DISPATCHED"); // 같은 배차에 또

            long cancelled = manifest(e3, processorCo, 100.0);
            cancel(cancelled);
            expectCode(addStop(transporter, d, cancelled, null, 1), 409, "ILLEGAL_TRANSITION");

            long small = manifest(e3, processorCo, 100.0);
            expectCode(addStop(transporter, d, small, null, 0), 409, "CONCURRENT_MODIFICATION"); // 현재 version 1
            addStop(transporter, d, small, null, 1).andExpect(status().isOk());
        }

        @Test
        @DisplayName("수동 배정 400 · 403 · 404: 처리 회사 다름 · 없는 인계서 · seq 범위 · 필수값, 다른 회사 운반자 403, 없는 배차 404")
        void addRejected() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long m = manifest(e1, processorCo, 100.0);
            long elsewhere = manifest(e1, otherProcessorCo, 100.0);

            expectCode(addStop(transporter, 999_999L, m, null, 0), 404, "DISPATCH_NOT_FOUND");
            expectCode(addStop(otherTransporter, d, m, null, 0), 403, "ACCESS_DENIED");
            expectCode(addStop(emitter, d, m, null, 0), 403, "ACCESS_DENIED");
            expectCode(addStop(transporter, d, elsewhere, null, 0), 400, "INVALID_INPUT");
            expectCode(addStop(transporter, d, 999_999L, null, 0), 400, "INVALID_INPUT");
            expectCode(addStop(transporter, d, m, 2, 0), 400, "INVALID_INPUT"); // 빈 배차는 seq 1 만
            expectCode(addStop(transporter, d, m, 0, 0), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches/" + d + "/stops"), transporter, "{\"manifestId\":" + m + "}"), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches/" + d + "/stops"), transporter, "{\"version\":0}"), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches/" + d + "/stops"), transporter, "{\"manifestId\":\"x\"}"), 400, "MALFORMED_REQUEST");
        }

        @Test
        @DisplayName("정지점 빼기 오류: 없는 배차 404 → 다른 회사 403 → version 없음 · 배차에 없는 정지점 400 → version 불일치 409")
        void removeRejected() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long m = manifest(e1, processorCo, 100.0);
            long notHere = manifest(e2, processorCo, 100.0);
            addStop(transporter, d, m, null, 0).andExpect(status().isOk());

            expectCode(perform(delete("/api/dispatches/999999/stops/" + m + "?version=1"), otherTransporter, null), 404, "DISPATCH_NOT_FOUND");
            expectCode(perform(delete("/api/dispatches/" + d + "/stops/" + m + "?version=1"), otherTransporter, null), 403, "ACCESS_DENIED");
            expectCode(perform(delete("/api/dispatches/" + d + "/stops/" + m), transporter, null), 400, "INVALID_INPUT");
            expectCode(perform(delete("/api/dispatches/" + d + "/stops/" + notHere + "?version=1"), transporter, null), 400, "INVALID_INPUT");
            expectCode(perform(delete("/api/dispatches/" + d + "/stops/" + m + "?version=0"), transporter, null), 409, "CONCURRENT_MODIFICATION");
            perform(delete("/api/dispatches/" + d + "/stops/" + m + "?version=1"), transporter, null)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.stops", empty()));
        }
    }

    // ───────────────────────── 확정 ─────────────────────────

    @Nested
    class Confirm {

        @Test
        @DisplayName("확정: CONFIRMED, 인계서 모두 ASSIGNED(운반 회사 = 차량 소속) + 이력, 이후 수정 · 재확정은 409 ILLEGAL_TRANSITION")
        void confirm() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long a = manifest(e1, processorCo, 500.0);
            long b = manifest(e2, processorCo, 500.0);
            addStop(transporter, d, a, null, 0).andExpect(status().isOk());
            addStop(transporter, d, b, null, 1).andExpect(status().isOk());

            perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":2}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CONFIRMED"))
                    .andExpect(jsonPath("$.version").value(3))
                    .andExpect(jsonPath("$.stops", hasSize(2)));

            for (long id : List.of(a, b)) {
                perform(get("/api/manifests/" + id), admin, null)
                        .andExpect(jsonPath("$.status").value("ASSIGNED"))
                        .andExpect(jsonPath("$.transporter.id").value(transporterCo))
                        .andExpect(jsonPath("$.history[*].to", contains("ASSIGNED")))
                        .andExpect(jsonPath("$.history[0].from").value("REQUESTED"))
                        .andExpect(jsonPath("$.history[0].actor.name").value("관리자"))
                        .andExpect(jsonPath("$.history[0].memo").value("배차 #" + d + " 확정"));
            }
            // 운반 회사가 지정됐으므로 운반자가 인계서를 볼 수 있고 인수할 수 있다 (W3 흐름으로 이어짐)
            perform(get("/api/manifests/" + a), transporter, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.allowedTransitions", contains("IN_TRANSIT")));

            long late = manifest(e3, processorCo, 100.0);
            expectCode(addStop(transporter, d, late, null, 3), 409, "ILLEGAL_TRANSITION");
            expectCode(perform(delete("/api/dispatches/" + d + "/stops/" + a + "?version=3"), transporter, null), 409, "ILLEGAL_TRANSITION");
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":3}"), 409, "ILLEGAL_TRANSITION");
            // 409 ILLEGAL_TRANSITION 이 CONCURRENT_MODIFICATION 보다 먼저, 400 이 409 보다 먼저
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":0}"), 409, "ILLEGAL_TRANSITION");
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{}"), 400, "INVALID_INPUT");
        }

        @Test
        @DisplayName("확정 오류: 없는 배차 404 → 관리자 아님 403 → version 없음 400 → 정지점 없음 409 NOTHING_TO_DISPATCH → version 불일치 409")
        void confirmErrors() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            expectCode(perform(post("/api/dispatches/999999/confirm"), transporter, "{\"version\":0}"), 404, "DISPATCH_NOT_FOUND");
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), transporter, "{\"version\":0}"), 403, "ACCESS_DENIED");
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{}"), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":5}"), 409, "NOTHING_TO_DISPATCH");

            long m = manifest(e1, processorCo, 100.0);
            addStop(transporter, d, m, null, 0).andExpect(status().isOk());
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":0}"), 409, "CONCURRENT_MODIFICATION");
            assertThat(jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, m)).isEqualTo("REQUESTED");
        }

        @Test
        @DisplayName("안전망: 정지점 인계서가 API 밖에서 REQUESTED 가 아니게 됐으면 확정은 409 ILLEGAL_TRANSITION, 아무것도 바뀌지 않는다")
        void confirmPreCheck() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long ok = manifest(e1, processorCo, 100.0);
            long gone = manifest(e2, processorCo, 100.0);
            addStop(transporter, d, ok, null, 0).andExpect(status().isOk());
            addStop(transporter, d, gone, null, 1).andExpect(status().isOk());
            // API 로 취소하면 §4d 로 정지점이 빠지므로, DB 를 직접 바꿔 "어긋난 상태"를 만든다
            jdbc.update("UPDATE manifest SET status = 'CANCELLED' WHERE manifest_id = ?", gone);
            em.clear(); // 테스트 트랜잭션의 영속성 컨텍스트에 남은 옛 엔티티를 버린다

            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":2}"), 409, "ILLEGAL_TRANSITION");
            assertThat(jdbc.queryForObject("SELECT status FROM dispatch WHERE dispatch_id = ?", String.class, d)).isEqualTo("PLANNED");
            assertThat(jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, ok)).isEqualTo("REQUESTED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM manifest_history WHERE manifest_id = ?", Integer.class, ok)).isZero();
        }
    }

    // ───────────────────────── 인계서 쪽 전이와 배차 (§4d) ─────────────────────────

    @Nested
    class ManifestSide {

        @Test
        @DisplayName("PLANNED 배차에 든 인계서를 W3 /transitions 로 ASSIGNED → 409 ALREADY_DISPATCHED (403 뒤, version 검사 앞), 빼면 다시 가능")
        void directAssignBlocked() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long m = manifest(e1, processorCo, 100.0);
            addStop(transporter, d, m, null, 0).andExpect(status().isOk());

            expectCode(transit(m, admin, "ASSIGNED", transporterCo, 0), 409, "ALREADY_DISPATCHED");
            expectCode(transit(m, admin, "ASSIGNED", transporterCo, 7), 409, "ALREADY_DISPATCHED"); // CONCURRENT_MODIFICATION 보다 먼저
            expectCode(transit(m, transporter, "ASSIGNED", transporterCo, 0), 403, "ACCESS_DENIED");  // 403 이 먼저
            assertThat(jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, m)).isEqualTo("REQUESTED");

            perform(delete("/api/dispatches/" + d + "/stops/" + m + "?version=1"), transporter, null).andExpect(status().isOk());
            transit(m, admin, "ASSIGNED", transporterCo, 0).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ASSIGNED"));
        }

        @Test
        @DisplayName("PLANNED 배차에 든 인계서 취소: 200, 같은 트랜잭션에서 정지점이 빠지고 seq · assignedKg · totalMeters · version 갱신")
        void cancelRemovesStop() throws Exception {
            long d = createDispatch(transporter, v1, processorCo);
            long a = manifest(e1, processorCo, 500.0);
            long c = manifest(e3, processorCo, 400.0);
            long b = manifest(e2, processorCo, 300.0);
            addStop(transporter, d, a, null, 0).andExpect(status().isOk());
            String twoStops = addStop(transporter, d, c, null, 1).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            long twoStopMeters = ((Number) JsonPath.read(twoStops, "$.totalMeters")).longValue();
            addStop(transporter, d, b, null, 2).andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops[*].manifestId", contains((int) a, (int) b, (int) c)));

            cancel(b);

            perform(get("/api/dispatches?date=" + DATE + "&vehicleId=" + v1), transporter, null)
                    .andExpect(jsonPath("$[0].stops[*].manifestId", contains((int) a, (int) c)))
                    .andExpect(jsonPath("$[0].stops[*].seq", contains(1, 2)))
                    .andExpect(jsonPath("$[0].assignedKg").value(900.0))
                    .andExpect(jsonPath("$[0].totalMeters").value((int) twoStopMeters))
                    .andExpect(jsonPath("$[0].version").value(4));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM route_stop WHERE manifest_id = ?", Integer.class, b)).isZero();
            assertThat(jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, b)).isEqualTo("CANCELLED");

            // 옛 version 으로 확정하면 409, 새 version 이면 남은 인계서만 ASSIGNED
            expectCode(perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":3}"), 409, "CONCURRENT_MODIFICATION");
            perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":4}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.stops", hasSize(2)));
            assertThat(jdbc.queryForList("SELECT status FROM manifest WHERE manifest_id IN (?, ?)", String.class, a, c))
                    .containsOnly("ASSIGNED");
        }

        @Test
        @DisplayName("배차에 없는 인계서 취소 · CONFIRMED 배차의 인계서 취소: 배차는 바뀌지 않는다 (확정 뒤에는 수정 불가)")
        void cancelOutsidePlanned() throws Exception {
            long free = manifest(e4, processorCo, 100.0);
            cancel(free);

            long d = createDispatch(transporter, v1, processorCo);
            long a = manifest(e1, processorCo, 100.0);
            long b = manifest(e2, processorCo, 100.0);
            addStop(transporter, d, a, null, 0).andExpect(status().isOk());
            addStop(transporter, d, b, null, 1).andExpect(status().isOk());
            perform(post("/api/dispatches/" + d + "/confirm"), admin, "{\"version\":2}").andExpect(status().isOk());

            transit(b, admin, "CANCELLED", null, 1).andExpect(status().isOk()); // ASSIGNED → CANCELLED (W3 규칙)
            perform(get("/api/dispatches?date=" + DATE + "&vehicleId=" + v1), admin, null)
                    .andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                    .andExpect(jsonPath("$[0].version").value(3))
                    .andExpect(jsonPath("$[0].stops[*].manifestId", contains((int) a, (int) b)));
        }
    }

    // ───────────────────────── helpers ─────────────────────────

    private long createDispatch(String token, long vehicleId, long processorId) throws Exception {
        String body = perform(post("/api/dispatches"), token, createBody(vehicleId, processorId))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private ResultActions addStop(String token, long dispatchId, long manifestId, Integer seq, long version) throws Exception {
        return perform(post("/api/dispatches/" + dispatchId + "/stops"), token,
                "{\"manifestId\":" + manifestId + ",\"seq\":" + seq + ",\"version\":" + version + "}");
    }

    private static String createBody(long vehicleId, long processorId) {
        return "{\"date\":\"" + DATE + "\",\"vehicleId\":" + vehicleId + ",\"processorId\":" + processorId + "}";
    }

    private static String planBody(long processorId, Long... vehicleIds) {
        StringBuilder ids = new StringBuilder();
        for (Long id : vehicleIds) ids.append(ids.isEmpty() ? "" : ",").append(id);
        return "{\"date\":\"" + DATE + "\",\"processorId\":" + processorId + ",\"vehicleIds\":[" + ids + "]}";
    }

    private static List<Long> longs(String json, String path) {
        List<Number> raw = JsonPath.read(json, path);
        return raw.stream().map(Number::longValue).toList();
    }

    /** W3 전이 API 로 취소 (JDBC 로 바꾸면 테스트 트랜잭션의 영속성 컨텍스트에 남은 엔티티와 어긋난다). */
    private void cancel(long manifestId) throws Exception {
        transit(manifestId, admin, "CANCELLED", null, 0).andExpect(status().isOk());
    }

    private ResultActions transit(long manifestId, String token, String to, Long transporterId, long version) throws Exception {
        return perform(post("/api/manifests/" + manifestId + "/transitions"), token,
                "{\"to\":\"" + to + "\",\"memo\":null,\"transporterId\":" + transporterId + ",\"version\":" + version + "}");
    }

    private long manifest(long emitterId, long processorId, double kg) {
        jdbc.update("""
                INSERT INTO manifest (emitter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'REQUESTED', 0, NOW(6), NOW(6))""", emitterId, processorId, wasteTypeId, kg);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertCompany(String name, String role, String bizNo, double lat, double lng) {
        jdbc.update("INSERT INTO company (name, role, biz_no, lat, lng, district, source) VALUES (?, ?, ?, ?, ?, '테스트구', 'SYNTH')",
                name, role, bizNo, lat, lng);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertVehicle(long transporterId, String plate, double capacityKg, double lat, double lng) {
        jdbc.update("INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng) VALUES (?, ?, ?, ?, ?)",
                transporterId, plate, capacityKg, lat, lng);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(request);
    }

    private static void expectCode(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private long company(String bizNo) {
        return jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = ?", Long.class, bizNo);
    }

    private String token(String email) {
        return token(userRepository.findByEmail(email).orElseThrow());
    }

    private String token(User user) {
        return jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }

    private User staff(String email, Role role, long companyId) {
        User user = User.createUser(email, "hash", "타사운반");
        user.setRole(role);
        user.setCompanyId(companyId);
        return userRepository.saveAndFlush(user);
    }
}

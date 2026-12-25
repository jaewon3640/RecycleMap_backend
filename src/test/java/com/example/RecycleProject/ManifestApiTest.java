package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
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
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 전자인계서 API (docs/w3-api-contract.md §4, §4b). 시드(db/demo/R__zzz_pivot_seed.sql)의 회사·계정을 쓰고, 각 테스트는 롤백된다.
 * 토큰은 로그인 API 대신 직접 만든다 (로컬 Redis 의 refresh:{userId} 를 건드리지 않기 위해, AdminAccessTest 와 같은 방식).
 */
class ManifestApiTest extends BaseTest {

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private long emitterCo, otherEmitterCo, transporterCo, otherTransporterCo, processorCo, otherProcessorCo, wasteTypeId;
    private String emitter, transporter, processor, admin, citizen;
    private String otherEmitter, otherTransporter, otherProcessor;

    @BeforeEach
    void setUp() {
        emitterCo = company("SYNTH-E-0001");
        otherEmitterCo = company("SYNTH-E-0002");
        transporterCo = company("SYNTH-T-0001");
        otherTransporterCo = company("SYNTH-T-0002");
        processorCo = company("SYNTH-P-0001");
        otherProcessorCo = company("SYNTH-P-0002");
        wasteTypeId = jdbc.queryForObject("SELECT waste_type_id FROM waste_type WHERE code = '51-01'", Long.class);

        emitter = token("emitter@recycle.com");
        transporter = token("transporter@recycle.com");
        processor = token("processor@recycle.com");
        admin = token("admin@recycle.com");
        citizen = token("user1@test.com");
        // 두 번째 회사 소속 계정 (시드는 역할별 1개라 테스트 안에서 만들고 롤백)
        otherEmitter = token(staff("other-emitter@test.com", Role.EMITTER_STAFF, otherEmitterCo));
        otherTransporter = token(staff("other-transporter@test.com", Role.TRANSPORTER_STAFF, otherTransporterCo));
        otherProcessor = token(staff("other-processor@test.com", Role.PROCESSOR_STAFF, otherProcessorCo));
    }

    // ───────────────────────── 생성 · 상세 · 전체 흐름 ─────────────────────────

    @Test
    @DisplayName("수거 요청: 201 REQUESTED, 배출 회사 = 로그인 사용자 회사, 이력 1건, 배출자는 취소만 가능")
    void create() throws Exception {
        perform(post("/api/manifests"), emitter, createBody(1200.0))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.wasteType.code").value("51-01"))
                .andExpect(jsonPath("$.wasteType.name").value("폐합성수지"))
                .andExpect(jsonPath("$.emitter.id").value(emitterCo))
                .andExpect(jsonPath("$.emitter.name").value("한빛제조"))
                .andExpect(jsonPath("$.processor.id").value(processorCo))
                .andExpect(jsonPath("$.transporter").value(nullValue()))
                .andExpect(jsonPath("$.declaredKg").value(1200.0))
                .andExpect(jsonPath("$.netKg").value(nullValue()))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.memo").value("2층 하역장"))
                .andExpect(jsonPath("$.weighing").value(nullValue()))
                .andExpect(jsonPath("$.history", hasSize(1)))
                .andExpect(jsonPath("$.history[0].from").value(nullValue()))
                .andExpect(jsonPath("$.history[0].to").value("REQUESTED"))
                .andExpect(jsonPath("$.history[0].actor.name").value("배출담당"))
                .andExpect(jsonPath("$.history[0].at").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.createdAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.allowedTransitions", contains("CANCELLED")))
                .andExpect(jsonPath("$.canWeigh").value(false));
    }

    @Test
    @DisplayName("수거 요청: 배출자가 아니면 403, 토큰 없으면 401, 입력이 틀리면 400 INVALID_INPUT")
    void createRejected() throws Exception {
        expectCode(perform(post("/api/manifests"), transporter, createBody(1200.0)), 403, "ACCESS_DENIED");
        expectCode(perform(post("/api/manifests"), admin, createBody(1200.0)), 403, "ACCESS_DENIED");
        expectCode(perform(post("/api/manifests"), citizen, createBody(1200.0)), 403, "ACCESS_DENIED");
        mockMvc.perform(post("/api/manifests").contentType(MediaType.APPLICATION_JSON).content(createBody(1200.0)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));

        expectCode(perform(post("/api/manifests"), emitter, createBody(-1.0)), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/manifests"), emitter, createBody(0.0)), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/manifests"), emitter, createBody(1.25)), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/manifests"), emitter, "{\"declaredKg\":10.0,\"processorId\":" + processorCo + "}"),
                400, "INVALID_INPUT"); // wasteTypeId 누락
        expectCode(perform(post("/api/manifests"), emitter,
                "{\"wasteTypeId\":" + wasteTypeId + ",\"declaredKg\":10.0,\"processorId\":" + transporterCo + "}"),
                400, "INVALID_INPUT"); // 처리 회사가 아님
    }

    @Test
    @DisplayName("전체 흐름: 요청 → 배차 → 인수 → 계근(RECEIVED) → 처리, 이력 행 수 = 상태 변경 횟수(생성 포함 5)")
    void fullFlow() throws Exception {
        long id = createManifest();

        transit(id, admin, "ASSIGNED", null, transporterCo, 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.transporter.name").value("그린운수"))
                .andExpect(jsonPath("$.version").value(1));
        transit(id, transporter, "IN_TRANSIT", null, null, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_TRANSIT"));

        // 처리자 상세: 계근 가능
        perform(get("/api/manifests/" + id), processor, null)
                .andExpect(jsonPath("$.canWeigh").value(true))
                .andExpect(jsonPath("$.allowedTransitions", empty()));

        weigh(id, processor, "{\"grossKg\":15200.0,\"tareKg\":14000.0,\"weighedAt\":\"2026-01-02T10:00:00+09:00\",\"version\":2}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.netKg").value(1200.0))
                .andExpect(jsonPath("$.weighing.grossKg").value(15200.0))
                .andExpect(jsonPath("$.weighing.tareKg").value(14000.0))
                .andExpect(jsonPath("$.weighing.netKg").value(1200.0))
                .andExpect(jsonPath("$.weighing.source").value("MANUAL"))
                .andExpect(jsonPath("$.weighing.scaleId").value(nullValue()))
                .andExpect(jsonPath("$.weighing.weighedAt").value("2026-01-02T10:00:00+09:00"))
                .andExpect(jsonPath("$.canWeigh").value(false))
                .andExpect(jsonPath("$.allowedTransitions", contains("PROCESSED", "REJECTED")));

        transit(id, processor, "PROCESSED", "처리 완료", null, 3).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSED"))
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.history[*].to", contains("REQUESTED", "ASSIGNED", "IN_TRANSIT", "RECEIVED", "PROCESSED")))
                .andExpect(jsonPath("$.history[1].from").value("REQUESTED"))
                .andExpect(jsonPath("$.history[1].actor.name").value("관리자"))
                .andExpect(jsonPath("$.history[4].memo").value("처리 완료"))
                .andExpect(jsonPath("$.allowedTransitions", empty()));

        Integer historyRows = jdbc.queryForObject("SELECT COUNT(*) FROM manifest_history WHERE manifest_id = ?", Integer.class, id);
        assertThat(historyRows).isEqualTo(5);
    }

    @Test
    @DisplayName("상세: 관리자는 아무 인계서나, 당사자가 아닌 회사·시민은 403, 없는 id 는 404")
    void detailAccess() throws Exception {
        long id = createManifest();
        perform(get("/api/manifests/" + id), admin, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.allowedTransitions", contains("ASSIGNED", "CANCELLED")));
        perform(get("/api/manifests/" + id), processor, null).andExpect(status().isOk());
        expectCode(perform(get("/api/manifests/" + id), otherEmitter, null), 403, "ACCESS_DENIED");
        expectCode(perform(get("/api/manifests/" + id), transporter, null), 403, "ACCESS_DENIED"); // 배차 전 운반자
        expectCode(perform(get("/api/manifests/" + id), citizen, null), 403, "ACCESS_DENIED");
        expectCode(perform(get("/api/manifests/999999999"), admin, null), 404, "MANIFEST_NOT_FOUND");
        expectCode(perform(get("/api/manifests/999999999"), otherEmitter, null), 404, "MANIFEST_NOT_FOUND");
    }

    // ───────────────────────── 전이 규칙 · 검사 순서 (계약 §4b-2) ─────────────────────────

    @Nested
    @DisplayName("전이 검사 순서: 404 → 403 → 400 → 409 ILLEGAL → 409 CONCURRENT")
    class TransitionOrder {

        @Test
        @DisplayName("404 가 403 보다 먼저: 권한 없는 사용자도 없는 인계서면 404")
        void notFoundBeforeForbidden() throws Exception {
            expectCode(transit(999999999L, citizen, "CANCELLED", null, null, 0), 404, "MANIFEST_NOT_FOUND");
            expectCode(transit(999999999L, otherTransporter, "IN_TRANSIT", null, null, null), 404, "MANIFEST_NOT_FOUND");
        }

        @Test
        @DisplayName("403(당사자 아님)이 400 보다 먼저: 남의 배출자가 version 없이 취소")
        void forbiddenPartyBeforeInvalid() throws Exception {
            long id = createManifest();
            expectCode(transit(id, otherEmitter, "CANCELLED", null, null, null), 403, "ACCESS_DENIED");
        }

        @Test
        @DisplayName("403(역할 불일치)이 400·409 보다 먼저: 배출자가 version 없이 인수, 운반자가 취소")
        void forbiddenRoleBeforeInvalidAndIllegal() throws Exception {
            long id = createManifest();
            expectCode(transit(id, emitter, "IN_TRANSIT", null, null, null), 403, "ACCESS_DENIED");
            expectCode(transit(id, processor, "CANCELLED", null, null, 0), 403, "ACCESS_DENIED");
            expectCode(transit(id, processor, "ASSIGNED", null, transporterCo, 0), 403, "ACCESS_DENIED");

            transit(id, admin, "ASSIGNED", null, transporterCo, 0).andExpect(status().isOk());
            expectCode(transit(id, transporter, "CANCELLED", null, null, 1), 403, "ACCESS_DENIED");
            expectCode(transit(id, otherTransporter, "IN_TRANSIT", null, null, 1), 403, "ACCESS_DENIED"); // 지정되지 않은 운반 회사
        }

        @Test
        @DisplayName("400 이 409 보다 먼저: REJECTED 의 memo · ASSIGNED 의 transporterId · version 누락")
        void invalidBeforeIllegal() throws Exception {
            long id = createManifest(); // REQUESTED: REJECTED 는 불법 전이지만 memo 누락 400 이 먼저
            expectCode(transit(id, processor, "REJECTED", null, null, 0), 400, "INVALID_INPUT");
            expectCode(transit(id, processor, "REJECTED", "  ", null, 0), 400, "INVALID_INPUT");
            expectCode(transit(id, admin, "ASSIGNED", null, null, 0), 400, "INVALID_INPUT");
            expectCode(transit(id, admin, "ASSIGNED", null, emitterCo, 0), 400, "INVALID_INPUT"); // 운반 회사가 아님
            expectCode(transit(id, emitter, "CANCELLED", null, null, null), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/manifests/" + id + "/transitions"), emitter, "{\"version\":0}"), 400, "INVALID_INPUT");
        }

        @Test
        @DisplayName("409 ILLEGAL_TRANSITION 이 CONCURRENT_MODIFICATION 보다 먼저: 틀린 version 으로 불법 전이")
        void illegalBeforeConcurrent() throws Exception {
            long id = createManifest();
            expectCode(transit(id, processor, "PROCESSED", null, null, 99), 409, "ILLEGAL_TRANSITION");
            expectCode(transit(id, processor, "REJECTED", "사유", null, 99), 409, "ILLEGAL_TRANSITION");
        }

        @Test
        @DisplayName("/transitions 로 RECEIVED 는 409 ILLEGAL_TRANSITION (계근으로만)")
        void receivedOnlyByWeighing() throws Exception {
            long id = inTransit();
            expectCode(transit(id, processor, "RECEIVED", null, null, 2), 409, "ILLEGAL_TRANSITION");
        }

        @Test
        @DisplayName("version 이 다르면 409 CONCURRENT_MODIFICATION, 상태·이력은 그대로")
        void staleVersion() throws Exception {
            long id = createManifest();
            expectCode(transit(id, emitter, "CANCELLED", null, null, 1), 409, "CONCURRENT_MODIFICATION");
            perform(get("/api/manifests/" + id), emitter, null)
                    .andExpect(jsonPath("$.status").value("REQUESTED"))
                    .andExpect(jsonPath("$.history", hasSize(1)));
        }

        @Test
        @DisplayName("취소의 memo 는 선택: 배출자 memo 없이 200, 관리자는 배차 뒤에도 취소 가능")
        void cancelMemoOptional() throws Exception {
            long id = createManifest();
            transit(id, emitter, "CANCELLED", null, null, 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"))
                    .andExpect(jsonPath("$.history[1].memo").value(nullValue()));

            long other = createManifest();
            transit(other, admin, "ASSIGNED", null, transporterCo, 0).andExpect(status().isOk());
            transit(other, admin, "CANCELLED", "배출자 요청", null, 1).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        @Test
        @DisplayName("반려: memo 와 함께면 200")
        void reject() throws Exception {
            long id = inTransit();
            weigh(id, processor, "{\"grossKg\":100.0,\"tareKg\":50.0,\"version\":2}").andExpect(status().isOk());
            transit(id, processor, "REJECTED", "이물질 혼입", null, 3).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REJECTED"))
                    .andExpect(jsonPath("$.history[4].memo").value("이물질 혼입"));
        }
    }

    // ───────────────────────── 계근 ─────────────────────────

    @Nested
    @DisplayName("수기 계근: 같은 검사 순서, 이미 계근됐으면 ALREADY_WEIGHED")
    class Weighing {

        @Test
        @DisplayName("404 → 403(운반자 · 남의 처리자 · 배출자) 순서")
        void notFoundThenForbidden() throws Exception {
            expectCode(weigh(999999999L, transporter, "{}"), 404, "MANIFEST_NOT_FOUND");
            long id = inTransit();
            expectCode(weigh(id, transporter, "{}"), 403, "ACCESS_DENIED");
            expectCode(weigh(id, emitter, "{}"), 403, "ACCESS_DENIED");
            expectCode(weigh(id, otherProcessor, "{}"), 403, "ACCESS_DENIED");
            expectCode(weigh(id, admin, "{\"grossKg\":10.0,\"tareKg\":5.0,\"version\":2}"), 403, "ACCESS_DENIED");
        }

        @Test
        @DisplayName("400: 필수값 누락 · 음수 · tare > gross · 소수 2자리 · 미래 weighedAt")
        void invalid() throws Exception {
            long id = inTransit();
            expectCode(weigh(id, processor, "{\"tareKg\":5.0,\"version\":2}"), 400, "INVALID_INPUT");
            expectCode(weigh(id, processor, "{\"grossKg\":10.0,\"version\":2}"), 400, "INVALID_INPUT");
            expectCode(weigh(id, processor, "{\"grossKg\":10.0,\"tareKg\":5.0}"), 400, "INVALID_INPUT");
            expectCode(weigh(id, processor, "{\"grossKg\":-1.0,\"tareKg\":0.0,\"version\":2}"), 400, "INVALID_INPUT");
            expectCode(weigh(id, processor, "{\"grossKg\":10.0,\"tareKg\":20.0,\"version\":2}"), 400, "INVALID_INPUT");
            expectCode(weigh(id, processor, "{\"grossKg\":10.25,\"tareKg\":5.0,\"version\":2}"), 400, "INVALID_INPUT");
            String future = OffsetDateTime.now(ZoneOffset.ofHours(9)).plusHours(1).toString();
            expectCode(weigh(id, processor, "{\"grossKg\":10.0,\"tareKg\":5.0,\"weighedAt\":\"" + future + "\",\"version\":2}"),
                    400, "INVALID_INPUT");
        }

        @Test
        @DisplayName("400 이 409 보다 먼저: 아직 운반 중이 아닌 인계서에 tare > gross")
        void invalidBeforeIllegal() throws Exception {
            long id = createManifest();
            expectCode(weigh(id, processor, "{\"grossKg\":10.0,\"tareKg\":20.0,\"version\":0}"), 400, "INVALID_INPUT");
            expectCode(weigh(id, processor, "{\"grossKg\":20.0,\"tareKg\":10.0,\"version\":99}"), 409, "ILLEGAL_TRANSITION");
        }

        @Test
        @DisplayName("weighedAt 없으면 서버 현재 시각, version 이 다르면 409 CONCURRENT_MODIFICATION")
        void defaultTimeAndStaleVersion() throws Exception {
            long id = inTransit();
            expectCode(weigh(id, processor, "{\"grossKg\":20.0,\"tareKg\":10.0,\"version\":1}"), 409, "CONCURRENT_MODIFICATION");

            OffsetDateTime before = OffsetDateTime.now().minusSeconds(1);
            String body = weigh(id, processor, "{\"grossKg\":20.0,\"tareKg\":10.0,\"version\":2}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.weighing.netKg").value(10.0))
                    .andReturn().getResponse().getContentAsString();
            OffsetDateTime weighedAt = OffsetDateTime.parse(JsonPath.read(body, "$.weighing.weighedAt"));
            assertThat(weighedAt).isAfter(before).isBefore(OffsetDateTime.now().plusSeconds(1));
        }

        @Test
        @DisplayName("이미 계근됐으면 409 ALREADY_WEIGHED (version 이 맞아도, 틀려도)")
        void alreadyWeighed() throws Exception {
            long id = inTransit();
            weigh(id, processor, "{\"grossKg\":20.0,\"tareKg\":10.0,\"version\":2}").andExpect(status().isOk());
            expectCode(weigh(id, processor, "{\"grossKg\":20.0,\"tareKg\":10.0,\"version\":3}"), 409, "ALREADY_WEIGHED");
            expectCode(weigh(id, processor, "{\"grossKg\":20.0,\"tareKg\":10.0,\"version\":2}"), 409, "ALREADY_WEIGHED");
            Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM weighing WHERE manifest_id = ?", Integer.class, id);
            assertThat(rows).isEqualTo(1);
        }
    }

    // ───────────────────────── 목록 ─────────────────────────

    @Test
    @DisplayName("목록: 당사자 것만, id 내림차순 커서, 마지막 페이지 nextCursor = null, status 필터")
    void list() throws Exception {
        long first = createManifest();
        long second = createManifest();
        long third = createManifest();
        transit(third, emitter, "CANCELLED", null, null, 0).andExpect(status().isOk());

        String page1 = perform(get("/api/manifests?size=2"), emitter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(third))
                .andExpect(jsonPath("$.items[1].id").value(second))
                .andExpect(jsonPath("$.nextCursor").value(String.valueOf(second)))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page1, "$.nextCursor");

        perform(get("/api/manifests?size=2&cursor=" + cursor), emitter, null)
                .andExpect(jsonPath("$.items[0].id").value(first))
                .andExpect(jsonPath("$.items[0].emitter.name").value("한빛제조"))
                .andExpect(jsonPath("$.items[0].wasteType.code").value("51-01"))
                .andExpect(jsonPath("$.items[0].netKg").value(nullValue()))
                .andExpect(jsonPath("$.items[0].version").doesNotExist()); // Summary 에는 상세 필드가 없다

        perform(get("/api/manifests?status=CANCELLED&size=100"), emitter, null)
                .andExpect(jsonPath("$.items[*].id", hasItem((int) third)))
                .andExpect(jsonPath("$.items[*].status", everyItem(is("CANCELLED"))));

        List<Integer> ours = List.of((int) first, (int) second, (int) third);
        perform(get("/api/manifests?size=100"), otherEmitter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", not(hasItems(ours.toArray()))));
        perform(get("/api/manifests?size=100"), processor, null)
                .andExpect(jsonPath("$.items[*].id", hasItems(ours.toArray())));
        perform(get("/api/manifests?size=100"), admin, null)
                .andExpect(jsonPath("$.items[*].id", hasItems(ours.toArray())));

        perform(get("/api/manifests"), emitter, null).andExpect(jsonPath("$.items.length()", lessThanOrEqualTo(20)));
    }

    @Test
    @DisplayName("목록: 마지막 페이지는 nextCursor null, size 범위 밖·잘못된 cursor·없는 status 는 400 INVALID_INPUT, 시민은 403")
    void listEdges() throws Exception {
        perform(get("/api/manifests?size=100"), otherTransporter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        expectCode(perform(get("/api/manifests?size=101"), admin, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/manifests?size=0"), admin, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/manifests?cursor=abc"), admin, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/manifests?status=FOO"), admin, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/manifests?status=requested"), emitter, null), 400, "INVALID_INPUT");
        expectCode(perform(get("/api/manifests"), citizen, null), 403, "ACCESS_DENIED");
        mockMvc.perform(get("/api/manifests")).andExpect(status().isUnauthorized());
    }

    // ───────────────────────── 보조 조회 ─────────────────────────

    @Test
    @DisplayName("GET /api/waste-types, GET /api/companies?role=")
    void lookups() throws Exception {
        perform(get("/api/waste-types"), emitter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == '51-01')].name", contains("폐합성수지")))
                .andExpect(jsonPath("$[0].id").isNumber())
                .andExpect(jsonPath("$[0].treatmentMethod").doesNotExist());
        perform(get("/api/companies?role=PROCESSOR"), emitter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].role", everyItem(is("PROCESSOR"))))
                .andExpect(jsonPath("$[*].id", hasItems((int) processorCo, (int) otherProcessorCo)))
                .andExpect(jsonPath("$[?(@.id == " + processorCo + ")].district", contains("강서구")));
        perform(get("/api/companies?role=TRANSPORTER"), admin, null)
                .andExpect(jsonPath("$[*].role", everyItem(is("TRANSPORTER"))));
        mockMvc.perform(get("/api/waste-types")).andExpect(status().isUnauthorized());
    }

    // ───────────────────────── helpers ─────────────────────────

    private long createManifest() throws Exception {
        String body = perform(post("/api/manifests"), emitter, createBody(1200.0))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    /** REQUESTED → ASSIGNED → IN_TRANSIT (version 2) */
    private long inTransit() throws Exception {
        long id = createManifest();
        transit(id, admin, "ASSIGNED", null, transporterCo, 0).andExpect(status().isOk());
        transit(id, transporter, "IN_TRANSIT", null, null, 1).andExpect(status().isOk());
        return id;
    }

    private String createBody(double declaredKg) {
        return "{\"wasteTypeId\":" + wasteTypeId + ",\"declaredKg\":" + declaredKg
                + ",\"processorId\":" + processorCo + ",\"memo\":\"2층 하역장\"}";
    }

    private ResultActions transit(long id, String token, String to, String memo, Long transporterId, Integer version) throws Exception {
        String body = "{\"to\":\"" + to + "\",\"memo\":" + (memo == null ? "null" : "\"" + memo + "\"")
                + ",\"transporterId\":" + transporterId + ",\"version\":" + version + "}";
        return perform(post("/api/manifests/" + id + "/transitions"), token, body);
    }

    private ResultActions weigh(long id, String token, String body) throws Exception {
        return perform(post("/api/manifests/" + id + "/weighing"), token, body);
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
        User user = User.createUser(email, "hash", "타사직원");
        user.setRole(role);
        user.setCompanyId(companyId);
        return userRepository.saveAndFlush(user);
    }
}

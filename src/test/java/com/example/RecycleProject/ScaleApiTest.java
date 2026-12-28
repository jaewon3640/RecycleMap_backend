package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.example.RecycleProject.scale.internal.service.ReadingReceiver;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.example.RecycleProject.ScaleFixture.DAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 계근기 · 수신 현황 · 보류 큐 API (docs/mqtt-api-contract.md §3 ~ §5d). 각 테스트는 롤백된다. */
class ScaleApiTest extends BaseTest {

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private ReadingReceiver receiver;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwordEncoder;
    private ScaleFixture f;
    private String admin, staff, otherStaff, transporter, citizen;
    private long staffId;

    @BeforeEach
    void setUp() {
        f = new ScaleFixture(jdbc);
        admin = token(userRepository.findByEmail("admin@recycle.com").orElseThrow());
        citizen = token(userRepository.findByEmail("user1@test.com").orElseThrow());
        User mine = user("scale-staff@test.com", Role.PROCESSOR_STAFF, f.processor);
        staffId = mine.getId();
        staff = token(mine);
        otherStaff = token(user("scale-other@test.com", Role.PROCESSOR_STAFF, f.otherProcessor));
        transporter = token(user("scale-transporter@test.com", Role.TRANSPORTER_STAFF, f.transporter));
    }

    // ───────────────────────── 계근기 · 권한 ─────────────────────────

    @Test
    @DisplayName("계근기 목록: 처리자는 자기 회사, 관리자는 아무 회사나")
    void scales() throws Exception {
        for (String url : List.of("/api/scales", "/api/scales?processorId=" + f.processor)) {
            call(get(url), staff, null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                    .andExpect(jsonPath("$[0].id").value(f.scale)).andExpect(jsonPath("$[0].processorId").value(f.processor))
                    .andExpect(jsonPath("$[0].name").value("테스트 계근대")).andExpect(jsonPath("$[0].status").value("ACTIVE"))
                    .andExpect(jsonPath("$[0].length()").value(4));
        }
        call(get("/api/scales?processorId=" + f.otherProcessor), admin, null).andExpect(jsonPath("$[*].id", contains((int) f.otherScale)));
        call(get("/api/scales"), admin, null).andExpect(jsonPath("$[*].id", hasItems((int) f.scale, (int) f.otherScale)));
    }

    @Test
    @DisplayName("조회 3종: 다른 회사 처리자 · 운반자 · 시민 403, 토큰 없으면 401")
    void viewersOnly() throws Exception {
        for (String path : List.of("/api/scales", "/api/weighing-feed", "/api/pending-readings")) {
            String url = path + "?processorId=" + f.processor;
            for (String token : List.of(otherStaff, transporter, citizen)) code(call(get(url), token, null), 403, "ACCESS_DENIED");
            mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
            call(get(url), staff, null).andExpect(status().isOk());
            call(get(url), admin, null).andExpect(status().isOk());
        }
    }

    // ───────────────────────── 수신 현황 ─────────────────────────

    @Test
    @DisplayName("피드: 결과 4종의 모양 (최신순), 필드는 계약 그대로 12개")
    void feed() throws Exception {
        long m1 = f.manifest("IN_TRANSIT", 700), m2 = f.manifest("IN_TRANSIT", 500);
        f.dispatch(f.vehicle, DAY, "CONFIRMED", m1, m2);
        receive("ok", 15200, 14000);
        receive("ok", 15200, 14000);
        receive("late", 15200, 14000);
        receiver.receive(f.topic(), f.body(f.id("no"), "없는차", 15200, 14000, DAY));
        receiver.receive(f.topic(), f.body(f.id("no"), "없는차", 15200, 14000, DAY));
        long pending = f.pendingId(f.id("no"));

        call(get("/api/weighing-feed"), staff, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].result", contains("DUPLICATE_IGNORED", "PENDING", "LATE_IGNORED", "DUPLICATE_IGNORED", "MATCHED")))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                // 보류 건의 중복: pendingId 는 있고 pendingStatus 는 null (§5d-7)
                .andExpect(jsonPath("$.items[0].pendingId").value(pending)).andExpect(jsonPath("$.items[0].pendingStatus").value(nullValue()))
                .andExpect(jsonPath("$.items[1].pendingId").value(pending)).andExpect(jsonPath("$.items[1].pendingStatus").value("PENDING"))
                .andExpect(jsonPath("$.items[1].reason").value("NO_CANDIDATE")).andExpect(jsonPath("$.items[1].allocations", empty()))
                .andExpect(jsonPath("$.items[2].manifestIds", contains((int) m1, (int) m2))).andExpect(jsonPath("$.items[2].allocations", empty()))
                .andExpect(jsonPath("$.items[3].manifestIds", empty())).andExpect(jsonPath("$.items[3].allocations", empty()))
                .andExpect(jsonPath("$.items[4].length()").value(12))
                .andExpect(jsonPath("$.items[4].messageId").value(f.id("ok"))).andExpect(jsonPath("$.items[4].scaleId").value(f.scale))
                .andExpect(jsonPath("$.items[4].plate").value(f.plate)).andExpect(jsonPath("$.items[4].netKg").value(1200.0))
                .andExpect(jsonPath("$.items[4].measuredAt").value("2027-05-03T10:35:00+09:00"))
                .andExpect(jsonPath("$.items[4].receivedAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.items[4].manifestIds", contains((int) m1, (int) m2)))
                .andExpect(jsonPath("$.items[4].allocations[0].manifestId").value(m1)).andExpect(jsonPath("$.items[4].allocations[0].netKg").value(700.0))
                .andExpect(jsonPath("$.items[4].allocations[1].netKg").value(500.0))
                .andExpect(jsonPath("$.items[4].pendingId").value(nullValue())).andExpect(jsonPath("$.items[4].pendingStatus").value(nullValue()))
                .andExpect(jsonPath("$.items[4].reason").value(nullValue()));
    }

    @Test
    @DisplayName("피드 필터(scaleId · result)와 커서, 관리자는 processorId 필수, 틀린 인자는 400")
    void feedFilters() throws Exception {
        for (int i = 0; i < 3; i++) receiver.receive(f.topic(), f.body(f.id("p" + i), "없는차", 2, 1, DAY));
        receiver.receive(ScaleFixture.topic(f.processor, 999999999), f.body(f.id("x"), 999999999, "없는차", 2, 1, DAY));

        call(get("/api/weighing-feed?scaleId=" + f.scale), staff, null).andExpect(jsonPath("$.items", hasSize(3)));
        call(get("/api/weighing-feed?result=MATCHED"), staff, null).andExpect(jsonPath("$.items", empty()));
        String body = call(get("/api/weighing-feed?result=PENDING&size=3"), staff, null).andExpect(jsonPath("$.items", hasSize(3)))
                .andReturn().getResponse().getContentAsString();
        call(get("/api/weighing-feed?size=3&cursor=" + JsonPath.read(body, "$.nextCursor")), staff, null)
                .andExpect(jsonPath("$.items[*].messageId", contains(f.id("p0")))).andExpect(jsonPath("$.nextCursor").value(nullValue()));

        code(call(get("/api/weighing-feed"), admin, null), 400, "INVALID_INPUT");
        for (String bad : List.of("result=FOO", "size=0", "size=101", "cursor=x", "cursor=-1")) {
            code(call(get("/api/weighing-feed?" + bad), staff, null), 400, "INVALID_INPUT");
        }
    }

    // ───────────────────────── 보류 큐 ─────────────────────────

    @Test
    @DisplayName("보류 목록: 원문 · 후보(그 회사의 IN_TRANSIT 요약), status 기본 PENDING, reason 필터")
    void pendingList() throws Exception {
        long candidate = f.manifest("IN_TRANSIT", 900);
        f.manifest("ASSIGNED", 900);
        f.manifest("IN_TRANSIT", 900, f.otherProcessor);
        receive("a", 15200, 14000);
        receiver.receive(f.topic(), (f.tag + " 깨짐").getBytes(StandardCharsets.UTF_8));

        call(get("/api/pending-readings"), staff, null).andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].reason").value("INVALID_PAYLOAD")).andExpect(jsonPath("$.items[0].rawPayload").value(f.tag + " 깨짐"))
                .andExpect(jsonPath("$.items[0].grossKg").value(nullValue())).andExpect(jsonPath("$.items[0].plate").value(nullValue()))
                .andExpect(jsonPath("$.items[1].messageId").value(f.id("a"))).andExpect(jsonPath("$.items[1].processorId").value(f.processor))
                .andExpect(jsonPath("$.items[1].reason").value("NO_CANDIDATE")).andExpect(jsonPath("$.items[1].status").value("PENDING"))
                .andExpect(jsonPath("$.items[1].grossKg").value(15200.0)).andExpect(jsonPath("$.items[1].tareKg").value(14000.0))
                .andExpect(jsonPath("$.items[1].resolvedManifestIds", empty())).andExpect(jsonPath("$.items[1].resolvedBy").value(nullValue()))
                .andExpect(jsonPath("$.items[1].candidates[*].id", contains((int) candidate)))
                .andExpect(jsonPath("$.items[1].candidates[0].wasteType.code").value("51-01"));
        call(get("/api/pending-readings?reason=INVALID_PAYLOAD"), staff, null).andExpect(jsonPath("$.items", hasSize(1)));
        call(get("/api/pending-readings?status=RESOLVED"), staff, null).andExpect(jsonPath("$.items", empty()));
        code(call(get("/api/pending-readings?status=FOO"), staff, null), 400, "INVALID_INPUT");
        code(call(get("/api/pending-readings?reason=FOO"), staff, null), 400, "INVALID_INPUT");
    }

    @Test
    @DisplayName("수동 매칭 2건: 비율 배분(나머지는 배열 마지막), 응답은 ManifestDetail 배열, 피드는 PENDING 그대로 allocations 만 채워진다")
    void resolveMany() throws Exception {
        long m1 = f.manifest("IN_TRANSIT", 100), m2 = f.manifest("IN_TRANSIT", 200);
        receive("a", 11000, 10000);
        long pending = f.pendingId(f.id("a"));

        resolve(pending, staff, "[" + m2 + "," + m1 + "]", null, null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(m2)).andExpect(jsonPath("$[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$[0].weighing.netKg").value(666.7)).andExpect(jsonPath("$[1].weighing.netKg").value(333.3))
                .andExpect(jsonPath("$[0].weighing.source").value("MQTT")).andExpect(jsonPath("$[0].weighing.scaleId").value(f.scale))
                .andExpect(jsonPath("$[0].weighing.allocation").value("PROPORTIONAL")).andExpect(jsonPath("$[0].weighing.truckNetKg").value(1000.0))
                .andExpect(jsonPath("$[0].weighing.weighedAt").value("2027-05-03T10:35:00+09:00"))
                .andExpect(jsonPath("$[0].history[-1:].kind", contains("TRANSITION"))).andExpect(jsonPath("$[0].history[-1:].actor.id", contains((int) staffId)))
                .andExpect(jsonPath("$[0].allowedTransitions", containsInAnyOrder("PROCESSED", "REJECTED")));
        assertThat(f.count("weighing", "message_id = ?", f.id("a"))).isEqualTo(2);

        call(get("/api/weighing-feed"), staff, null).andExpect(jsonPath("$.items[0].result").value("PENDING"))
                .andExpect(jsonPath("$.items[0].pendingStatus").value("RESOLVED"))
                .andExpect(jsonPath("$.items[0].manifestIds", contains((int) m2, (int) m1)))
                .andExpect(jsonPath("$.items[0].allocations[*].netKg", contains(666.7, 333.3)));
        call(get("/api/pending-readings?status=RESOLVED"), staff, null)
                .andExpect(jsonPath("$.items[0].resolvedManifestIds", contains((int) m2, (int) m1)))
                .andExpect(jsonPath("$.items[0].resolvedBy").value(staffId)).andExpect(jsonPath("$.items[0].resolvedAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.items[0].candidates", empty()));
        // 끝난 보류 건의 메시지가 다시 와도 중복일 뿐
        receive("a", 11000, 10000);
        assertThat(f.results(f.id("a"))).containsExactly("PENDING", "DUPLICATE_IGNORED");
    }

    @Test
    @DisplayName("관리자 수동 매칭: 무게 하나만 고칠 수 있고, 등록되지 않은 계근기면 scaleId 는 null")
    void resolveByAdmin() throws Exception {
        long m = f.manifest("IN_TRANSIT", 100);
        receiver.receive(ScaleFixture.topic(f.processor, 999999999), f.body(f.id("a"), 999999999, f.plate, 11000, 10000, DAY));
        resolve(f.pendingId(f.id("a")), admin, "[" + m + "]", "11500", null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].weighing.netKg").value(1500.0)).andExpect(jsonPath("$[0].weighing.scaleId").value(nullValue()))
                .andExpect(jsonPath("$[0].weighing.allocation").value("SINGLE"));
    }

    @Test
    @DisplayName("수동 매칭 검사 순서: 404 → 403 → 400 → 409")
    void resolveErrors() throws Exception {
        long m = f.manifest("IN_TRANSIT", 100), assigned = f.manifest("ASSIGNED", 100), elsewhere = f.manifest("IN_TRANSIT", 100, f.otherProcessor);
        receive("a", 11000, 10000);
        long p = f.pendingId(f.id("a"));

        code(resolve(999999999, citizen, "[]", null, null), 404, "PENDING_READING_NOT_FOUND");
        for (String token : List.of(otherStaff, transporter, citizen)) code(resolve(p, token, "[]", null, null), 403, "ACCESS_DENIED");
        for (String ids : List.of("null", "[]", "[null]", "[" + m + "," + m + "]", "[999999999]", "[" + m + ",999999999]")) {
            code(resolve(p, staff, ids, null, null), 400, "INVALID_INPUT");
        }
        code(resolve(p, staff, "[" + m + "]", "-1", null), 400, "INVALID_INPUT");
        code(resolve(p, staff, "[" + m + "]", "9999", null), 400, "INVALID_INPUT"); // 보류 행의 tare 10000 보다 가볍다
        code(resolve(p, staff, "[\"x\"]", null, null), 400, "MALFORMED_REQUEST");
        assertThat(f.weighings(m) + f.weighings(assigned) + f.weighings(elsewhere)).isZero();
    }

    @Test
    @DisplayName("409: 인수 전 · 다른 처리 회사 ILLEGAL_TRANSITION")
    void resolveIllegal() throws Exception {
        long assigned = f.manifest("ASSIGNED", 100);
        receive("a", 11000, 10000);
        code(resolve(f.pendingId(f.id("a")), staff, "[" + assigned + "]", null, null), 409, "ILLEGAL_TRANSITION");
    }

    @Test
    @DisplayName("409: 다른 처리 회사의 인계서")
    void resolveElsewhere() throws Exception {
        long elsewhere = f.manifest("IN_TRANSIT", 100, f.otherProcessor);
        receive("a", 11000, 10000);
        code(resolve(f.pendingId(f.id("a")), admin, "[" + elsewhere + "]", null, null), 409, "ILLEGAL_TRANSITION");
    }

    @Test
    @DisplayName("409: 이미 계근된 인계서 ALREADY_WEIGHED")
    void resolveWeighed() throws Exception {
        receiver.receive(f.topic(), f.body(f.id("a"), "없는차", 11000, 10000, DAY));
        long m = f.loaded(100);
        receive("b", 11000, 10000);
        code(resolve(f.pendingId(f.id("a")), staff, "[" + m + "]", null, null), 409, "ALREADY_WEIGHED");
    }

    @Test
    @DisplayName("INVALID_PAYLOAD 는 무게 필수, 측정 시각을 못 읽었으면 받은 시각을 쓴다")
    void resolveInvalidPayload() throws Exception {
        long m = f.manifest("IN_TRANSIT", 100);
        receive("a", 10000, 11000);
        long p = f.pendingId(f.id("a"));
        code(resolve(p, staff, "[" + m + "]", null, null), 400, "INVALID_INPUT");
        code(resolve(p, staff, "[" + m + "]", "11000", null), 400, "INVALID_INPUT");
        resolve(p, staff, "[" + m + "]", "11000", "10000").andExpect(status().isOk()).andExpect(jsonPath("$[0].netKg").value(1000.0));

        long m2 = f.manifest("IN_TRANSIT", 100);
        receiver.receive(f.topic(), f.tag.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> broken = jdbc.queryForMap("SELECT pending_id, created_at FROM pending_reading WHERE raw_payload = ?", f.tag);
        resolve(((Number) broken.get("pending_id")).longValue(), staff, "[" + m2 + "]", "2", "1").andExpect(status().isOk());
        assertThat(jdbc.queryForMap("SELECT weighed_at FROM weighing WHERE manifest_id = ?", m2).get("weighed_at")).isEqualTo(broken.get("created_at"));
    }

    @Test
    @DisplayName("폐기: memo 필수, 폐기한 건은 다시 처리할 수 없다 (ALREADY_RESOLVED)")
    void discard() throws Exception {
        long m = f.manifest("IN_TRANSIT", 100);
        receive("a", 11000, 10000);
        long p = f.pendingId(f.id("a"));
        code(discard(999999999, staff, "\"x\""), 404, "PENDING_READING_NOT_FOUND");
        code(discard(p, otherStaff, "null"), 403, "ACCESS_DENIED");
        code(discard(p, staff, "null"), 400, "INVALID_INPUT");
        code(discard(p, staff, "\"  \""), 400, "INVALID_INPUT");
        code(discard(p, staff, "\"" + "가".repeat(501) + "\""), 400, "INVALID_INPUT");
        discard(p, staff, "\"테스트 메시지\"").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISCARDED"))
                .andExpect(jsonPath("$.memo").value("테스트 메시지")).andExpect(jsonPath("$.resolvedBy").value(staffId))
                .andExpect(jsonPath("$.resolvedManifestIds", empty()));
        call(get("/api/weighing-feed"), staff, null).andExpect(jsonPath("$.items[0].pendingStatus").value("DISCARDED"))
                .andExpect(jsonPath("$.items[0].allocations", empty()));
        code(discard(p, staff, "\"또\""), 409, "ALREADY_RESOLVED");
    }

    @Test
    @DisplayName("폐기한 건을 매칭하면 409 ALREADY_RESOLVED")
    void resolveAfterDiscard() throws Exception {
        long m = f.manifest("IN_TRANSIT", 100);
        receive("a", 11000, 10000);
        long p = f.pendingId(f.id("a"));
        discard(p, admin, "\"중복 계근\"").andExpect(status().isOk());
        code(resolve(p, staff, "[" + m + "]", null, null), 409, "ALREADY_RESOLVED");
        assertThat(f.status(m)).isEqualTo("IN_TRANSIT");
    }

    // ───────────────────────── 인계서 상세 · 시드 ─────────────────────────

    @Test
    @DisplayName("인계서 상세: 이력의 kind 로 늦은 계근 경고를 구분한다")
    void historyKind() throws Exception {
        long m = f.loaded(1000);
        receive("a", 11000, 10000);
        receive("b", 11000, 10000);
        call(get("/api/manifests/" + m), staff, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.history[*].kind", contains("TRANSITION", "WARNING")))
                .andExpect(jsonPath("$.history[1].from").value("RECEIVED")).andExpect(jsonPath("$.history[1].to").value("RECEIVED"))
                .andExpect(jsonPath("$.history[1].actor.name").value("system-scale"));
    }

    @Test
    @DisplayName("V6 적용, 시드 계근기는 처리 회사마다 1~2대, V6 에는 계근기 데이터가 없다")
    void seed() throws Exception {
        assertThat(f.count("flyway_schema_history", "version = '6' AND success = 1")).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(c.biz_no, '=', COUNT(*)) FROM scale s JOIN company c ON c.company_id = s.processor_id
                WHERE c.biz_no LIKE 'SYNTH-P-%' GROUP BY c.biz_no ORDER BY c.biz_no""", String.class))
                .containsExactly("SYNTH-P-0001=2", "SYNTH-P-0002=1");
        String v6 = new String(getClass().getResourceAsStream("/db/migration/V6__mqtt_weighing.sql").readAllBytes(), StandardCharsets.UTF_8);
        assertThat(v6).doesNotContainIgnoringCase("INSERT INTO scale").doesNotContainIgnoringCase("INSERT INTO `scale`");
    }

    @Test
    @DisplayName("system-scale 은 로그인할 수 없다: 이메일 형식이 아니라 API 에서 막히고, 저장된 값도 어떤 비밀번호와도 맞지 않는다")
    void systemUserCannotLogIn() throws Exception {
        String hash = jdbc.queryForObject("SELECT password_hash FROM `user` WHERE email = 'system-scale'", String.class);
        for (String password : List.of("1234", hash, "system-scale")) {
            code(mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"system-scale\",\"password\":\"" + password + "\"}")), 400, "VALIDATION_ERROR");
            assertThat(passwordEncoder.matches(password, hash)).isFalse();
        }
    }

    private void receive(String name, double gross, double tare) {
        receiver.receive(f.topic(), f.body(f.id(name), gross, tare));
    }

    private ResultActions resolve(long id, String token, String manifestIds, String gross, String tare) throws Exception {
        return call(post("/api/pending-readings/" + id + "/resolve"), token,
                "{\"manifestIds\":" + manifestIds + ",\"grossKg\":" + gross + ",\"tareKg\":" + tare + "}");
    }

    private ResultActions discard(long id, String token, String memo) throws Exception {
        return call(post("/api/pending-readings/" + id + "/discard"), token, "{\"memo\":" + memo + "}");
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(request);
    }

    private static void code(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private String token(User user) {
        return jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }

    private User user(String email, Role role, long companyId) {
        User user = User.createUser(email, "hash", "직원");
        user.setRole(role);
        user.setCompanyId(companyId);
        return userRepository.saveAndFlush(user);
    }
}

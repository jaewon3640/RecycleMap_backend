package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 불일치 · 관리도 · 클레임 API (docs/w6-api-contract.md §4, §4b, §5) — 권한 · 검사 순서 · 응답 형식. 각 테스트는 롤백된다.
 * 커밋이 필요한 대사 잡은 DiscrepancyRunTest, 동시 요청은 ClaimConcurrencyTest 에 있다.
 */
class DiscrepancyApiTest extends BaseTest {

    private static final LocalDateTime AT = LocalDateTime.of(2001, 3, 15, 12, 0);

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;

    private SettlementFixture fx;
    private long emitterCo, otherCo, transporterCo, processorCo, emitterUser;
    private String admin, emitter, otherEmitter, transporter, processor, citizen;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        emitterCo = fx.company("EMITTER");
        otherCo = fx.company("EMITTER");
        transporterCo = fx.company("TRANSPORTER");
        processorCo = fx.company("PROCESSOR");
        admin = token("admin@recycle.com");
        citizen = token("user1@test.com");
        emitterUser = fx.staff("EMITTER_STAFF", emitterCo);
        emitter = jwt.createAccessToken(emitterUser, Role.EMITTER_STAFF, emitterCo);
        otherEmitter = jwt.createAccessToken(fx.staff("EMITTER_STAFF", otherCo), Role.EMITTER_STAFF, otherCo);
        transporter = jwt.createAccessToken(fx.staff("TRANSPORTER_STAFF", transporterCo), Role.TRANSPORTER_STAFF, transporterCo);
        processor = jwt.createAccessToken(fx.staff("PROCESSOR_STAFF", processorCo), Role.PROCESSOR_STAFF, processorCo);
    }

    // ───────────────────────── 권한 ─────────────────────────

    @Test
    @DisplayName("권한: 토큰 없으면 401, 관리자 전용은 배출자도 403, 목록은 운반 · 처리 · 시민 403 (인자가 틀려도 403 이 먼저)")
    void roles() throws Exception {
        long d = discrepancy(emitterCo, "FIXED");
        long claim = claim(d, "950");
        List<MockHttpServletRequestBuilder> all = List.of(
                post("/api/discrepancies/runs"), get("/api/discrepancies/runs"), get("/api/spc/summary"),
                post("/api/discrepancies/" + d + "/dismiss"), post("/api/claims/" + claim + "/accept"), post("/api/claims/" + claim + "/reject"),
                get("/api/discrepancies"), get("/api/discrepancies/" + d), get("/api/claims"), get("/api/claims/" + claim),
                get("/api/spc/generators/" + emitterCo + "/chart"), post("/api/claims"));
        for (MockHttpServletRequestBuilder request : all) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        }
        for (String token : List.of(transporter, processor, citizen)) {
            for (String url : List.of("/api/discrepancies?size=0", "/api/discrepancies/" + d, "/api/claims?size=0", "/api/claims/" + claim,
                    "/api/spc/generators/" + emitterCo + "/chart?from=x")) {
                expectCode(perform(get(url), token, null), 403, "ACCESS_DENIED");
            }
            expectCode(perform(post("/api/claims"), token, "{}"), 403, "ACCESS_DENIED");
        }
        for (String token : List.of(emitter, transporter, processor, citizen)) {
            expectCode(perform(post("/api/discrepancies/runs?period=xx"), token, null), 403, "ACCESS_DENIED");
            expectCode(perform(get("/api/discrepancies/runs"), token, null), 403, "ACCESS_DENIED");
            expectCode(perform(get("/api/spc/summary"), token, null), 403, "ACCESS_DENIED");
            for (String url : List.of("/api/discrepancies/" + d + "/dismiss", "/api/claims/" + claim + "/accept", "/api/claims/" + claim + "/reject")) {
                expectCode(perform(post(url), token, "{}"), 403, "ACCESS_DENIED");
            }
        }
        expectCode(perform(post("/api/claims"), admin, "{}"), 403, "ACCESS_DENIED"); // 클레임은 배출자만 만든다
    }

    @Test
    @DisplayName("남의 것 403, 없는 id 는 403 보다 먼저 404, 깨진 본문은 맨 먼저 400 MALFORMED_REQUEST")
    void othersAndMissing() throws Exception {
        long d = discrepancy(emitterCo, "FIXED");
        long claim = claim(d, "950");
        for (String url : List.of("/api/discrepancies/" + d, "/api/claims/" + claim, "/api/spc/generators/" + emitterCo + "/chart")) {
            expectCode(perform(get(url), otherEmitter, null), 403, "ACCESS_DENIED");
            perform(get(url), emitter, null).andExpect(status().isOk());
            perform(get(url), admin, null).andExpect(status().isOk());
        }
        expectCode(perform(post("/api/claims"), otherEmitter, claimBody(d, "950", "x")), 403, "ACCESS_DENIED");

        expectCode(perform(get("/api/discrepancies/999999999"), emitter, null), 404, "DISCREPANCY_NOT_FOUND");
        expectCode(perform(post("/api/discrepancies/999999999/dismiss"), emitter, "{}"), 404, "DISCREPANCY_NOT_FOUND");
        expectCode(perform(post("/api/claims"), emitter, claimBody(999999999, "950", "x")), 404, "DISCREPANCY_NOT_FOUND");
        expectCode(perform(get("/api/claims/999999999"), emitter, null), 404, "CLAIM_NOT_FOUND");
        expectCode(perform(post("/api/claims/999999999/accept"), emitter, "{}"), 404, "CLAIM_NOT_FOUND");
        expectCode(perform(post("/api/claims/999999999/reject"), admin, "{}"), 404, "CLAIM_NOT_FOUND");
        expectCode(perform(get("/api/spc/generators/999999999/chart"), emitter, null), 404, "RESOURCE_NOT_FOUND");
        expectCode(perform(get("/api/spc/generators/" + processorCo + "/chart"), admin, null), 404, "RESOURCE_NOT_FOUND"); // 배출 회사가 아님
        expectCode(perform(post("/api/claims/999999999/accept"), emitter, "{bad"), 400, "MALFORMED_REQUEST");
    }

    // ───────────────────────── 불일치 목록 ─────────────────────────

    @Test
    @DisplayName("목록: 최신 먼저 · 필터 · 쪽 나누기, 배출자는 generatorId 를 무시하고 자기 것만")
    void list() throws Exception {
        long m = manifest(emitterCo, 1000, 1200);
        long d1 = fx.discrepancy(m, "FIXED"), d2 = fx.discrepancy(m, "SPC_RULE1"), d3 = discrepancy(emitterCo, "SPC_RULE2");
        long other = discrepancy(otherCo, "FIXED");
        String mine = "/api/discrepancies?generatorId=" + emitterCo;

        perform(get(mine), admin, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", contains((int) d3, (int) d2, (int) d1)))
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(1));
        perform(get(mine + "&size=2&page=1"), admin, null)
                .andExpect(jsonPath("$.items[*].id", contains((int) d1)))
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(2));
        perform(get(mine + "&page=9"), admin, null).andExpect(status().isOk()).andExpect(jsonPath("$.items", empty()));
        perform(get(mine + "&method=SPC_RULE1&status=OPEN&period=2001-03"), admin, null).andExpect(jsonPath("$.items[*].id", contains((int) d2)));
        perform(get(mine + "&period=2001-04"), admin, null).andExpect(jsonPath("$.totalElements").value(0)).andExpect(jsonPath("$.totalPages").value(0));
        perform(get("/api/discrepancies?generatorId=" + otherCo), emitter, null)
                .andExpect(jsonPath("$.items[*].id", contains((int) d3, (int) d2, (int) d1)));
        perform(get("/api/discrepancies?size=100"), admin, null).andExpect(jsonPath("$.items[*].id", hasItems((int) other, (int) d1)));

        perform(get("/api/discrepancies/" + d1), emitter, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(13))
                .andExpect(jsonPath("$.manifestId").value(m)).andExpect(jsonPath("$.generatorId").value(emitterCo))
                .andExpect(jsonPath("$.generatorName", startsWith("정산EMITTER"))).andExpect(jsonPath("$.period").value("2001-03"))
                .andExpect(jsonPath("$.declaredKg").value(1000.0)).andExpect(jsonPath("$.netKg").value(1200.0))
                .andExpect(jsonPath("$.errorRate").value(0.2)).andExpect(jsonPath("$.method").value("FIXED"))
                .andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.detectedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.runId").isNumber()).andExpect(jsonPath("$.dismissMemo").value(nullValue()));
    }

    @Test
    @DisplayName("목록 400: size 0 · 101, page -1, 없는 method · status, 기간 형식")
    void listErrors() throws Exception {
        for (String query : List.of("size=0", "size=101", "page=-1", "method=FOO", "status=FOO", "period=2001-13", "period=2001-3")) {
            expectCode(perform(get("/api/discrepancies?" + query), admin, null), 400, "INVALID_INPUT");
        }
        for (String query : List.of("size=0", "size=101", "page=-1", "status=FOO")) {
            expectCode(perform(get("/api/claims?" + query), emitter, null), 400, "INVALID_INPUT");
        }
        for (String url : List.of("/api/discrepancies/runs?period=x", "/api/spc/summary", "/api/spc/summary?period=2001-00")) {
            expectCode(perform(get(url), admin, null), 400, "INVALID_INPUT");
        }
        for (String url : List.of("/api/discrepancies/runs", "/api/discrepancies/runs?period=2001-13", "/api/discrepancies/runs?period=9998-01")) {
            expectCode(perform(post(url), admin, null), 400, "INVALID_INPUT");
        }
    }

    @Test
    @DisplayName("미래 달은 잡 실행뿐 아니라 조회도 400, 이번 달은 된다 (§4c-5)")
    void futurePeriod() throws Exception {
        YearMonth now = YearMonth.now(ZoneId.of("Asia/Seoul"));
        String chart = "/api/spc/generators/" + emitterCo + "/chart?from=";
        for (String url : List.of("/api/discrepancies?period=%s", "/api/discrepancies/runs?period=%s", "/api/spc/summary?period=%s", chart + now + "&to=%s")) {
            expectCode(perform(get(url.formatted(now.plusMonths(1))), admin, null), 400, "INVALID_INPUT");
            perform(get(url.formatted(now)), admin, null).andExpect(status().isOk());
        }
        expectCode(perform(post("/api/discrepancies/runs?period=" + now.plusMonths(1)), admin, null), 400, "INVALID_INPUT");
        for (String url : List.of("/api/discrepancies", "/api/discrepancies/runs")) perform(get(url), admin, null).andExpect(status().isOk()); // 생략 = 모든 달
    }

    @Test
    @DisplayName("검사 순서: 열린 클레임이 있는 인계서면 닫힌 행으로 클레임해도 INVALID_DISCREPANCY_STATUS 보다 CLAIM_EXISTS 가 먼저 (§4c-5)")
    void claimExistsBeforeStatus() throws Exception {
        long m = manifest(emitterCo, 1000, 1200);
        long open = fx.discrepancy(m, "FIXED"), closed = fx.discrepancy(m, "SPC_RULE1");
        perform(post("/api/discrepancies/" + closed + "/dismiss"), admin, "{\"memo\":\"확인함\"}").andExpect(status().isOk());
        expectCode(perform(post("/api/claims"), emitter, claimBody(closed, "950", "x")), 409, "INVALID_DISCREPANCY_STATUS");
        claim(open, "950");
        expectCode(perform(post("/api/claims"), emitter, claimBody(closed, "950", "x")), 409, "CLAIM_EXISTS");
    }

    @Test
    @DisplayName("dismiss: memo 필수(500자), OPEN 일 때만, 닫은 뒤에는 클레임도 못 한다")
    void dismiss() throws Exception {
        long d = discrepancy(emitterCo, "FIXED");
        String url = "/api/discrepancies/" + d + "/dismiss";
        for (String body : List.of("{}", "{\"memo\":\" \"}", "{\"memo\":\"" + "가".repeat(501) + "\"}")) {
            expectCode(perform(post(url), admin, body), 400, "INVALID_INPUT");
        }
        perform(post(url), admin, "{\"memo\":\"계근기 점검 중\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISMISSED")).andExpect(jsonPath("$.dismissMemo").value("계근기 점검 중"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM weighing_discrepancy WHERE discrepancy_id = ? AND dismissed_by IS NOT NULL AND dismissed_at IS NOT NULL",
                Integer.class, d)).isEqualTo(1);
        expectCode(perform(post(url), admin, "{\"memo\":\"다시\"}"), 409, "INVALID_DISCREPANCY_STATUS");
        expectCode(perform(post("/api/claims"), emitter, claimBody(d, "950", "x")), 409, "INVALID_DISCREPANCY_STATUS");

        long claimed = discrepancy(emitterCo, "FIXED");
        claim(claimed, "950");
        expectCode(perform(post("/api/discrepancies/" + claimed + "/dismiss"), admin, "{\"memo\":\"x\"}"), 409, "INVALID_DISCREPANCY_STATUS");
    }

    // ───────────────────────── 클레임 ─────────────────────────

    @Test
    @DisplayName("클레임 만들기: 201 · 불일치는 CLAIMED, 같은 인계서의 다른 방식 행으로도 두 번째는 409 CLAIM_EXISTS")
    void createClaim() throws Exception {
        long m = manifest(emitterCo, 1000, 1200);
        long d = fx.discrepancy(m, "FIXED"), sibling = fx.discrepancy(m, "SPC_RULE1");
        perform(post("/api/claims"), emitter, claimBody(d, "1000.125", "트럭 공차가 틀렸습니다")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(22))
                .andExpect(jsonPath("$.id").isNumber()).andExpect(jsonPath("$.discrepancyId").value(d)).andExpect(jsonPath("$.manifestId").value(m))
                .andExpect(jsonPath("$.generatorId").value(emitterCo)).andExpect(jsonPath("$.generatorName", startsWith("정산EMITTER")))
                .andExpect(jsonPath("$.declaredKg").value(1000.0)).andExpect(jsonPath("$.netKg").value(1200.0))
                .andExpect(jsonPath("$.errorRate").value(0.2)).andExpect(jsonPath("$.method").value("FIXED"))
                .andExpect(jsonPath("$.claimedKg").value(1000.125)).andExpect(jsonPath("$.reason").value("트럭 공차가 틀렸습니다"))
                .andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.expectedAdjustAmount").value(nullValue())) // 정산 전
                .andExpect(jsonPath("$.settlementPeriod").value(nullValue())).andExpect(jsonPath("$.expectedSettlementPeriod").value("2001-03"))
                .andExpect(jsonPath("$.decidedBy").value(nullValue())).andExpect(jsonPath("$.decidedAt").value(nullValue()))
                .andExpect(jsonPath("$.decisionMemo").value(nullValue())).andExpect(jsonPath("$.adjustLedgerId").value(nullValue()))
                .andExpect(jsonPath("$.createdBy").value(emitterUser)).andExpect(jsonPath("$.createdAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.version").value(0));
        assertThat(fx.discrepancyStatus(d)).isEqualTo("CLAIMED");
        assertThat(fx.discrepancyStatus(sibling)).isEqualTo("OPEN");
        for (long again : List.of(d, sibling)) {
            expectCode(perform(post("/api/claims"), emitter, claimBody(again, "950", "x")), 409, "CLAIM_EXISTS");
        }
    }

    @Test
    @DisplayName("클레임 400: 불일치 누락 · 무게 누락/0/음수/소수 4자리/너무 큼 · 사유 누락/501자. 소수 3자리와 정수, 1.5000 은 된다")
    void claimErrors() throws Exception {
        long d = discrepancy(emitterCo, "FIXED");
        expectCode(perform(post("/api/claims"), emitter, "{\"claimedKg\":1,\"reason\":\"x\"}"), 400, "INVALID_INPUT");
        for (String kg : List.of("null", "0", "-1", "1.0001", "1000000000", "1e400")) {
            expectCode(perform(post("/api/claims"), emitter, claimBody(d, kg, "x")), 400, "INVALID_INPUT");
        }
        for (String reason : List.of("", " ", "가".repeat(501))) {
            expectCode(perform(post("/api/claims"), emitter, claimBody(d, "1", reason)), 400, "INVALID_INPUT");
        }
        assertThat(fx.discrepancyStatus(d)).isEqualTo("OPEN");
        for (String kg : List.of("0.001", "999999999.999", "1.5000", "700")) {
            perform(post("/api/claims"), emitter, claimBody(discrepancy(emitterCo, "FIXED"), kg, "x")).andExpect(status().isCreated());
        }
    }

    @Test
    @DisplayName("거절: memo 필수, 불일치는 OPEN 으로 돌아가 다시 클레임할 수 있고, 끝난 클레임은 409 INVALID_CLAIM_STATUS")
    void reject() throws Exception {
        long d = discrepancy(emitterCo, "FIXED");
        long c = claim(d, "950");
        expectCode(perform(post("/api/claims/" + c + "/reject"), admin, "{}"), 400, "INVALID_INPUT");
        perform(post("/api/claims/" + c + "/reject"), admin, "{\"memo\":\"계근표와 같습니다\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.decisionMemo").value("계근표와 같습니다"))
                .andExpect(jsonPath("$.decidedBy").isNumber()).andExpect(jsonPath("$.decidedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.version").value(1));
        assertThat(fx.discrepancyStatus(d)).isEqualTo("OPEN");
        expectCode(perform(post("/api/claims/" + c + "/reject"), admin, "{\"memo\":\"또\"}"), 409, "INVALID_CLAIM_STATUS");
        expectCode(perform(post("/api/claims/" + c + "/accept"), admin, null), 409, "INVALID_CLAIM_STATUS");
        assertThat(claim(d, "960")).isGreaterThan(c);

        perform(get("/api/claims"), emitter, null).andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.items[1].id").value(c));
        perform(get("/api/claims?status=REJECTED"), emitter, null).andExpect(jsonPath("$.items[*].id", contains((int) c)));
        perform(get("/api/claims"), otherEmitter, null).andExpect(jsonPath("$.items", empty()));
        perform(get("/api/claims?size=100"), admin, null).andExpect(jsonPath("$.items[*].id", hasItem((int) c)));
    }

    @Test
    @DisplayName("정산 예정 달: 처리 전이면 null, 처리되면 계근한 달이 아니라 PROCESSED 된 달, 정산되면 settlementPeriod 와 같다 (§4c-9)")
    void expectedSettlementPeriod() throws Exception {
        LocalDateTime lastOfMarch = LocalDateTime.of(2001, 3, 31, 23, 59, 59);
        long m = fx.weighed(emitterCo, transporterCo, processorCo, 1000, 1200, lastOfMarch, "RECEIVED");
        String url = "/api/claims/" + claim(fx.discrepancy(m, "FIXED"), "950");
        perform(get(url), emitter, null).andExpect(jsonPath("$.expectedSettlementPeriod").value(nullValue())).andExpect(jsonPath("$.settlementPeriod").value(nullValue()));

        jdbc.update("UPDATE manifest SET status = 'PROCESSED' WHERE manifest_id = ?", m);
        jdbc.update("INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at) VALUES (?, 'RECEIVED', 'PROCESSED', ?, '2001-04-01 00:00:00')", m, emitterUser);
        em.clear();
        perform(get(url), emitter, null).andExpect(jsonPath("$.expectedSettlementPeriod").value("2001-04")).andExpect(jsonPath("$.settlementPeriod").value(nullValue()));
        perform(get("/api/claims"), emitter, null).andExpect(jsonPath("$.items[0].expectedSettlementPeriod").value("2001-04"));

        settle(m, emitterCo, 1200, "2001-04");
        perform(get(url), emitter, null).andExpect(jsonPath("$.expectedSettlementPeriod").value("2001-04")).andExpect(jsonPath("$.settlementPeriod").value("2001-04"));
    }

    @Test
    @DisplayName("수락: 정산 전이면 409 NOT_SETTLED 이고 아무것도 바뀌지 않는다")
    void acceptNotSettled() throws Exception {
        long d = discrepancy(emitterCo, "FIXED");
        long c = claim(d, "950");
        expectCode(perform(post("/api/claims/" + c + "/accept"), admin, "{}"), 409, "NOT_SETTLED");
        perform(get("/api/claims/" + c), emitter, null).andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.version").value(0));
        assertThat(fx.discrepancyStatus(d)).isEqualTo("CLAIMED");
        assertThat(fx.ledgerRows(emitterCo)).isZero();
    }

    @Test
    @DisplayName("수락: 정산에 쓴 단가로 ADJUST 1행(CHARGE 의 기간), 인계서의 행은 RESOLVED 이고 DISMISSED 는 그대로")
    void accept() throws Exception {
        fx.price("EMITTER", 77777, LocalDate.of(2001, 1, 1));
        long m = manifest(emitterCo, 1000, 1200);
        settle(m, emitterCo, 93332, "2001-04");                    // 1200 × 77777 / 1000 = 93332.4. 계근은 3월, 정산은 4월
        fx.price("EMITTER", 10, LocalDate.of(2001, 2, 1));         // 정산한 뒤에 추가된 과거 단가는 쓰지 않는다
        fx.price("EMITTER", 99999, LocalDate.of(2001, 5, 1));
        long d = fx.discrepancy(m, "FIXED"), sibling = fx.discrepancy(m, "SPC_RULE1"), closed = fx.discrepancy(m, "SPC_RULE2");
        jdbc.update("UPDATE weighing_discrepancy SET status = 'DISMISSED' WHERE discrepancy_id = ?", closed);
        long c = claim(d, "1000.5");
        // (1000.5 - 1200) × 77777 / 1000 = -15516.5115 → -15517
        perform(get("/api/claims/" + c), admin, null).andExpect(jsonPath("$.expectedAdjustAmount").value(-15517))
                .andExpect(jsonPath("$.expectedSettlementPeriod").value("2001-04"))
                .andExpect(jsonPath("$.settlementPeriod").value("2001-04"));   // 계근한 달(3월)이 아니라 CHARGE 의 기간

        String body = perform(post("/api/claims/" + c + "/accept"), admin, null).andExpect(status().isOk()) // memo 는 선택: 본문이 없어도 된다
                .andExpect(jsonPath("$.status").value("ACCEPTED")).andExpect(jsonPath("$.expectedAdjustAmount").value(-15517))
                .andExpect(jsonPath("$.settlementPeriod").value("2001-04"))
                .andExpect(jsonPath("$.adjustLedgerId").isNumber()).andExpect(jsonPath("$.version").value(1))
                .andReturn().getResponse().getContentAsString();
        int ledgerId = JsonPath.read(body, "$.adjustLedgerId");
        assertThat(jdbc.queryForMap("SELECT company_id, type, amount, period, manifest_id, idempotency_key FROM settlement_ledger WHERE ledger_id = ?", ledgerId))
                .containsEntry("company_id", emitterCo).containsEntry("type", "ADJUST").containsEntry("amount", -15517L)
                .containsEntry("period", "2001-04").containsEntry("manifest_id", null).containsEntry("idempotency_key", "claim-" + c + "#0");
        assertThat(List.of(d, sibling, closed)).extracting(fx::discrepancyStatus).containsExactly("RESOLVED", "RESOLVED", "DISMISSED");
        assertThat(fx.snapshot(emitterCo)).isEqualTo(fx.ledgerSum(emitterCo)).isEqualTo(93332 - 15517);

        expectCode(perform(post("/api/claims/" + c + "/accept"), admin, "{}"), 409, "INVALID_CLAIM_STATUS");
        expectCode(perform(post("/api/claims"), emitter, claimBody(sibling, "900", "x")), 409, "INVALID_DISCREPANCY_STATUS");
        assertThat(fx.ledgerRows(emitterCo)).isEqualTo(2);
    }

    @Test
    @DisplayName("수락: 조정액이 0 이면(같은 무게, 0.5원 미만) 원장을 쓰지 않고 adjustLedgerId = null, 청구가 느는 클레임은 +")
    void acceptZeroAndPositive() throws Exception {
        fx.price("EMITTER", 1000, LocalDate.of(2001, 1, 1));
        for (String kg : List.of("1200", "1200.499", "1200.5")) {
            long m = manifest(emitterCo, 1000, 1200);
            settle(m, emitterCo, 1200, "2001-03");
            long c = claim(fx.discrepancy(m, "FIXED"), kg);
            int rows = fx.ledgerRows(emitterCo);
            boolean zero = !kg.equals("1200.5"); // 0.5원은 올림
            perform(post("/api/claims/" + c + "/accept"), admin, "{\"memo\":\"확인\"}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.expectedAdjustAmount").value(zero ? 0 : 1)).andExpect(jsonPath("$.decisionMemo").value("확인"))
                    .andExpect(jsonPath("$.adjustLedgerId").value(zero ? nullValue() : notNullValue()));
            assertThat(fx.ledgerRows(emitterCo) - rows).isEqualTo(zero ? 0 : 1);
        }
    }

    // ───────────────────────── 관리도 · 요약 ─────────────────────────

    @Test
    @DisplayName("관리도: 계근 시각 순 · 기준선 · Rule 표시, from ~ to 밖의 점도 기준선과 연속에는 들어간다")
    void chart() throws Exception {
        for (int i = 0; i < 20; i++) weighed(emitterCo, 1000, i % 2 == 0 ? 1000 : 1020, LocalDateTime.of(2001, 1, 1 + i, 9, 0)); // CL 0.01
        long outlier = weighed(emitterCo, 1000, 1300, LocalDateTime.of(2001, 3, 9, 9, 0));
        long first = weighed(emitterCo, 1000, 1015, LocalDateTime.of(2001, 3, 1, 9, 0)); // 늦게 입력됐지만 먼저 잰 것
        fx.weighed(emitterCo, transporterCo, processorCo, 1000, 5000, LocalDateTime.of(2001, 3, 5, 9, 0), "REJECTED"); // 대상 아님
        String url = "/api/spc/generators/" + emitterCo + "/chart";

        perform(get(url + "?from=2001-03&to=2001-03"), emitter, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.generatorId").value(emitterCo))
                .andExpect(jsonPath("$.baseline.length()").value(5))
                .andExpect(jsonPath("$.baseline.n").value(20)).andExpect(jsonPath("$.baseline.centerLine").value(0.01))
                .andExpect(jsonPath("$.baseline.sigma").value(0.0177305)).andExpect(jsonPath("$.baseline.ucl").value(0.0631915))
                .andExpect(jsonPath("$.baseline.lcl").value(-0.0431915))
                .andExpect(jsonPath("$.points[*].manifestId", contains((int) first, (int) outlier)))
                .andExpect(jsonPath("$.points[0].length()").value(6))
                .andExpect(jsonPath("$.points[0].measuredAt").value("2001-03-01T09:00:00+09:00"))
                .andExpect(jsonPath("$.points[*].errorRate", contains(0.015, 0.3)))
                .andExpect(jsonPath("$.points[*].rule1", contains(false, true)))
                .andExpect(jsonPath("$.points[*].rule2", contains(false, false)))
                .andExpect(jsonPath("$.points[*].inBaseline", contains(false, false)));
        perform(get(url + "?from=2001-01&to=2001-03"), admin, null).andExpect(jsonPath("$.points", hasSize(22)))
                .andExpect(jsonPath("$.points[?(@.inBaseline == true)]", hasSize(20)));
        perform(get(url), admin, null).andExpect(jsonPath("$.points", empty())).andExpect(jsonPath("$.baseline.n").value(20)); // 최근 12개월
    }

    @Test
    @DisplayName("관리도: 기준 건수가 모자라면 baseline = null 이고 점은 그대로, 이력이 없어도 200")
    void chartWithoutBaseline() throws Exception {
        String url = "/api/spc/generators/" + emitterCo + "/chart?from=2001-01&to=2001-12";
        perform(get(url), emitter, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.baseline").value(nullValue())).andExpect(jsonPath("$.points", empty()));
        for (int i = 0; i < 19; i++) weighed(emitterCo, 1000, 3000, AT.plusHours(i));
        perform(get(url), emitter, null).andExpect(jsonPath("$.baseline").value(nullValue())).andExpect(jsonPath("$.points", hasSize(19)))
                .andExpect(jsonPath("$.points[?(@.rule1 == true || @.rule2 == true || @.inBaseline == true)]", empty()));
    }

    @Test
    @DisplayName("관리도 400: from · to 하나만, 순서가 거꾸로, 25개월, 형식. 24개월은 된다")
    void chartErrors() throws Exception {
        String url = "/api/spc/generators/" + emitterCo + "/chart";
        for (String query : List.of("?from=2001-01", "?to=2001-01", "?from=2001-02&to=2001-01", "?from=2001-01&to=2003-01", "?from=2001&to=2001-02")) {
            expectCode(perform(get(url + query), emitter, null), 400, "INVALID_INPUT");
        }
        perform(get(url + "?from=2001-01&to=2002-12"), emitter, null).andExpect(status().isOk());
    }

    @Test
    @DisplayName("요약: 그 달 배출자마다 대상 건수와 방식별 불일치 수, 불일치가 없는 배출자는 0")
    void summary() throws Exception {
        long m = manifest(emitterCo, 1000, 1200);
        manifest(emitterCo, 1000, 1000);
        fx.discrepancy(m, "FIXED");
        fx.discrepancy(m, "SPC_RULE2");
        manifest(otherCo, 1000, 1000);
        fx.weighed(otherCo, transporterCo, processorCo, 0, 100, AT, "RECEIVED"); // 신고량 0 은 대상 아님
        String row = "$[?(@.generatorId == " + emitterCo + ")]", other = "$[?(@.generatorId == " + otherCo + ")]";
        perform(get("/api/spc/summary?period=2001-03"), admin, null).andExpect(status().isOk())
                .andExpect(jsonPath(row + ".points", contains(2))).andExpect(jsonPath(row + ".fixedCount", contains(1)))
                .andExpect(jsonPath(row + ".rule1Count", contains(0))).andExpect(jsonPath(row + ".rule2Count", contains(1)))
                .andExpect(jsonPath(row + ".name", contains(startsWith("정산EMITTER"))))
                .andExpect(jsonPath(other + ".points", contains(1))).andExpect(jsonPath(other + ".fixedCount", contains(0)));
    }

    @Test
    @DisplayName("요약의 기준선 상태: 모든 달의 대상 건수로 세고 19건이면 false, 20건이면 true (§4c-2)")
    void summaryBaseline() throws Exception {
        for (int i = 0; i < 18; i++) weighed(emitterCo, 1000, 1000, LocalDateTime.of(2001, 1, 1 + i, 9, 0));
        manifest(emitterCo, 1000, 1000);
        fx.weighed(emitterCo, transporterCo, processorCo, 1000, 1000, AT, "REJECTED"); // 대상 아님
        String row = "$[?(@.generatorId == " + emitterCo + ")]";
        perform(get("/api/spc/summary?period=2001-03"), admin, null).andExpect(jsonPath(row + ".points", contains(1)))
                .andExpect(jsonPath(row + ".length()", contains(8)))
                .andExpect(jsonPath(row + ".baselineCount", contains(19))).andExpect(jsonPath(row + ".baselineReady", contains(false)));
        weighed(emitterCo, 1000, 1000, AT.plusMonths(2)); // 조회한 달보다 뒤의 건도 "지금까지"에 들어간다
        perform(get("/api/spc/summary?period=2001-03"), admin, null).andExpect(jsonPath(row + ".points", contains(1)))
                .andExpect(jsonPath(row + ".baselineCount", contains(20))).andExpect(jsonPath(row + ".baselineReady", contains(true)));
    }

    // ───────────────────────── helpers ─────────────────────────

    private long manifest(long emitterId, double declaredKg, double netKg) {
        return weighed(emitterId, declaredKg, netKg, AT);
    }

    private long weighed(long emitterId, double declaredKg, double netKg, LocalDateTime at) {
        return fx.weighed(emitterId, transporterCo, processorCo, declaredKg, netKg, at, "PROCESSED");
    }

    private long discrepancy(long emitterId, String method) {
        return fx.discrepancy(manifest(emitterId, 1000, 1200), method);
    }

    /** 정산 잡이 쓴 것과 같은 CHARGE 행. */
    private void settle(long manifestId, long companyId, long amount, String period) {
        fx.ledger(companyId, "CHARGE", amount, period);
        jdbc.update("UPDATE settlement_ledger SET manifest_id = ? WHERE company_id = ? AND manifest_id IS NULL AND type = 'CHARGE'", manifestId, companyId);
    }

    private long claim(long discrepancyId, String kg) throws Exception {
        String body = perform(post("/api/claims"), emitter, claimBody(discrepancyId, kg, "다시 재 주세요"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static String claimBody(long discrepancyId, String kg, String reason) {
        return "{\"discrepancyId\":" + discrepancyId + ",\"claimedKg\":" + kg + ",\"reason\":\"" + reason + "\"}";
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(request);
    }

    private static void expectCode(ResultActions actions, int status, String code) throws Exception {
        actions.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.message").isNotEmpty());
    }
}

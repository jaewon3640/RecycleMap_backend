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
 * 정산 API (docs/w5-api-contract.md §2, §2b, §2c) — 단가 · 조회 · 지급/입금/조정 · 대사 · 권한. 각 테스트는 롤백된다.
 * 실제 커밋이 필요한 정산 잡은 SettlementRunTest, 동시 요청은 SettlementIdempotencyTest 에 있다.
 */
class SettlementApiTest extends BaseTest {

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private SettlementFixture fx;
    private long emitterCo, otherEmitterCo, transporterCo, processorCo;
    private String admin, emitter, transporter, processor, citizen;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        emitterCo = fx.company("EMITTER");
        otherEmitterCo = fx.company("EMITTER");
        transporterCo = fx.company("TRANSPORTER");
        processorCo = fx.company("PROCESSOR");
        admin = token(userRepository.findByEmail("admin@recycle.com").orElseThrow());
        citizen = token(userRepository.findByEmail("user1@test.com").orElseThrow());
        emitter = token(staff(Role.EMITTER_STAFF, emitterCo));
        transporter = token(staff(Role.TRANSPORTER_STAFF, transporterCo));
        processor = token(staff(Role.PROCESSOR_STAFF, processorCo));
    }

    // ───────────────────────── 권한 ─────────────────────────

    @Test
    @DisplayName("관리자 전용 API: 토큰 없으면 401, 다른 역할은 403 (본문 · 헤더가 틀려도 403 이 먼저)")
    void adminOnly() throws Exception {
        List<String> posts = List.of("/api/unit-prices", "/api/settlements/2001-01/run", "/api/settlements/xx/payments",
                "/api/settlements/xx/receipts", "/api/settlements/adjustments", "/api/settlements/reconcile");
        for (String url : posts) {
            mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
            for (String token : List.of(emitter, transporter, processor, citizen)) {
                expectCode(perform(post(url), token, "{}"), 403, "ACCESS_DENIED");
            }
        }
        for (String url : List.of("/api/settlements/runs", "/api/settlements/xx/summary")) {
            mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
            expectCode(perform(get(url), emitter, null), 403, "ACCESS_DENIED");
        }
        for (String url : List.of("/api/unit-prices", "/api/settlements/ledger", "/api/settlements/balances", "/api/settlements/balances/history")) {
            mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
            expectCode(perform(get(url), citizen, null), 403, "ACCESS_DENIED"); // 시민은 정산 대상이 아니다
        }
    }

    // ───────────────────────── 단가 ─────────────────────────

    @Test
    @DisplayName("단가 추가 201 · 같은 키 409 DUPLICATE_PRICE · 새 validFrom 은 추가, 다른 역할은 자기 역할 단가만")
    void prices() throws Exception {
        perform(post("/api/unit-prices"), admin, price("EMITTER", "150000", "2026-12-01"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.wasteType.id").value(fx.wasteTypeId))
                .andExpect(jsonPath("$.wasteType.name").value("정산테스트"))
                .andExpect(jsonPath("$.partyRole").value("EMITTER"))
                .andExpect(jsonPath("$.pricePerTon").value(150000))
                .andExpect(jsonPath("$.validFrom").value("2026-12-01"));
        expectCode(perform(post("/api/unit-prices"), admin, price("EMITTER", "160000", "2026-12-01")), 409, "DUPLICATE_PRICE");
        perform(post("/api/unit-prices"), admin, price("EMITTER", "160000", "2027-01-01")).andExpect(status().isCreated());
        perform(post("/api/unit-prices"), admin, price("PROCESSOR", "80000", "2026-12-01")).andExpect(status().isCreated());

        String url = "/api/unit-prices?wasteTypeId=" + fx.wasteTypeId;
        perform(get(url), admin, null).andExpect(jsonPath("$", hasSize(3)));
        perform(get(url + "&partyRole=EMITTER"), admin, null).andExpect(jsonPath("$[*].pricePerTon", contains(160000, 150000)));
        perform(get(url), processor, null).andExpect(jsonPath("$[*].partyRole", contains("PROCESSOR")));
        perform(get(url + "&partyRole=EMITTER"), processor, null).andExpect(jsonPath("$[*].partyRole", contains("PROCESSOR")));
        perform(get(url), transporter, null).andExpect(jsonPath("$", empty()));
        expectCode(perform(get(url + "&partyRole=FOO"), admin, null), 400, "INVALID_INPUT");
    }

    @Test
    @DisplayName("단가 400: 없는 종류 · 역할 누락 · 음수 · 소수 · 날짜 누락, 없는 enum 은 MALFORMED_REQUEST")
    void priceErrors() throws Exception {
        expectCode(perform(post("/api/unit-prices"), admin,
                "{\"wasteTypeId\":999999,\"partyRole\":\"EMITTER\",\"pricePerTon\":1,\"validFrom\":\"2026-12-01\"}"), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/unit-prices"), admin,
                "{\"wasteTypeId\":" + fx.wasteTypeId + ",\"pricePerTon\":1,\"validFrom\":\"2026-12-01\"}"), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/unit-prices"), admin, price("EMITTER", "-1", "2026-12-01")), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/unit-prices"), admin, price("EMITTER", "100.5", "2026-12-01")), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/unit-prices"), admin,
                "{\"wasteTypeId\":" + fx.wasteTypeId + ",\"partyRole\":\"EMITTER\",\"pricePerTon\":1}"), 400, "INVALID_INPUT");
        expectCode(perform(post("/api/unit-prices"), admin, price("FOO", "1", "2026-12-01")), 400, "MALFORMED_REQUEST");
    }

    // ───────────────────────── 원장 · 잔액 · 추이 · 요약 ─────────────────────────

    @Test
    @DisplayName("원장: 관리자는 필터 · 커서, 다른 역할은 companyId 를 무시하고 자기 회사만")
    void ledger() throws Exception {
        for (int i = 1; i <= 5; i++) fx.ledger(emitterCo, "CHARGE", i * 100, "2001-01");
        fx.ledger(emitterCo, "RECEIPT", -50, "2001-02");
        fx.ledger(otherEmitterCo, "CHARGE", 999, "2001-01");

        String first = perform(get("/api/settlements/ledger?size=4&companyId=" + emitterCo), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].amount", contains(-50, 500, 400, 300)))
                .andExpect(jsonPath("$.items[0].type").value("RECEIPT"))
                .andExpect(jsonPath("$.items[0].company.id").value(emitterCo))
                .andExpect(jsonPath("$.items[0].company.role").value("EMITTER"))
                .andExpect(jsonPath("$.items[0].manifestId").value(nullValue()))
                .andExpect(jsonPath("$.items[0].createdAt", endsWith("+09:00")))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");
        perform(get("/api/settlements/ledger?size=4&companyId=" + emitterCo + "&cursor=" + cursor), admin, null)
                .andExpect(jsonPath("$.items[*].amount", contains(200, 100)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        perform(get("/api/settlements/ledger?period=2001-01&size=100"), admin, null)
                .andExpect(jsonPath("$.items[*].company.id", hasItems((int) emitterCo, (int) otherEmitterCo)))
                .andExpect(jsonPath("$.items[*].period", everyItem(is("2001-01"))));
        perform(get("/api/settlements/ledger?type=RECEIPT&period=2001-02&companyId=" + emitterCo), admin, null)
                .andExpect(jsonPath("$.items[*].amount", contains(-50)));

        perform(get("/api/settlements/ledger?companyId=" + otherEmitterCo), emitter, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(6)))
                .andExpect(jsonPath("$.items[*].company.id", everyItem(is((int) emitterCo))));
        perform(get("/api/settlements/ledger"), transporter, null).andExpect(jsonPath("$.items", empty()));

        for (String bad : List.of("period=2001-13", "type=FOO", "size=0", "size=101", "cursor=x")) {
            expectCode(perform(get("/api/settlements/ledger?" + bad), admin, null), 400, "INVALID_INPUT");
        }
    }

    @Test
    @DisplayName("잔액: SNAPSHOT 기준, 관리자는 전체 · 회사별, 다른 역할은 자기 회사만, 원장이 없으면 0, 없는 회사는 빈 목록")
    void balances() throws Exception {
        fx.ledger(emitterCo, "CHARGE", 180000, "2001-01");
        fx.ledger(otherEmitterCo, "CHARGE", 7000, "2001-01");

        perform(get("/api/settlements/balances"), admin, null)
                .andExpect(jsonPath("$[?(@.company.id == " + emitterCo + ")].balance", contains(180000)))
                .andExpect(jsonPath("$[?(@.company.id == " + otherEmitterCo + ")].balance", contains(7000)));
        perform(get("/api/settlements/balances?companyId=" + otherEmitterCo), emitter, null)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].company.id").value(emitterCo))
                .andExpect(jsonPath("$[0].balance").value(180000))
                .andExpect(jsonPath("$[0].source").value("SNAPSHOT"))
                .andExpect(jsonPath("$[0].asOf", endsWith("+09:00")));
        perform(get("/api/settlements/balances"), transporter, null).andExpect(jsonPath("$[*].balance", contains(0)));
        perform(get("/api/settlements/balances?companyId=999999999"), admin, null).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
    }

    @Test
    @DisplayName("추이: 모든 달을 오래된 순으로, 빈 달은 직전 누적 잔액, 첫 원장 전은 0, from 이전 원장도 누적에 든다")
    void history() throws Exception {
        fx.ledger(emitterCo, "CHARGE", 1000, "2001-02");
        fx.ledger(emitterCo, "RECEIPT", -300, "2001-02");
        fx.ledger(emitterCo, "CHARGE", 50, "2001-05");
        fx.ledger(emitterCo, "CHARGE", 9, "2001-07"); // to 뒤
        fx.ledger(otherEmitterCo, "CHARGE", 5555, "2001-02");

        String url = "/api/settlements/balances/history?companyId=" + emitterCo;
        perform(get(url + "&from=2001-01&to=2001-06"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].period", contains("2001-01", "2001-02", "2001-03", "2001-04", "2001-05", "2001-06")))
                .andExpect(jsonPath("$[*].closingBalance", contains(0, 700, 700, 700, 750, 750)));
        perform(get(url + "&from=2001-04&to=2001-05"), admin, null)
                .andExpect(jsonPath("$[*].closingBalance", contains(700, 750)));
        // 다른 역할은 companyId 무시
        perform(get("/api/settlements/balances/history?companyId=" + otherEmitterCo + "&from=2001-02&to=2001-02"), emitter, null)
                .andExpect(jsonPath("$[*].closingBalance", contains(700)));
    }

    @Test
    @DisplayName("추이 인자: 둘 다 생략하면 최근 12개월, 24개월까지, 400 = 관리자 companyId 없음 · from > to · 25개월 · 하나만 줌 · 형식")
    void historyArguments() throws Exception {
        String url = "/api/settlements/balances/history?companyId=" + emitterCo;
        YearMonth now = YearMonth.now(ZoneId.of("Asia/Seoul"));
        perform(get(url), admin, null)
                .andExpect(jsonPath("$", hasSize(12)))
                .andExpect(jsonPath("$[0].period").value(now.minusMonths(11).toString()))
                .andExpect(jsonPath("$[11].period").value(now.toString()));
        perform(get("/api/settlements/balances/history"), emitter, null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(12)));
        perform(get(url + "&from=2001-01&to=2002-12"), admin, null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(24)));

        expectCode(perform(get("/api/settlements/balances/history?from=2001-01&to=2001-02"), admin, null), 400, "INVALID_INPUT");
        for (String bad : List.of("&from=2001-03&to=2001-02", "&from=2001-01&to=2003-01", "&from=2001-01", "&to=2001-01", "&from=2001-1&to=2001-02")) {
            expectCode(perform(get(url + bad), admin, null), 400, "INVALID_INPUT");
        }
    }

    @Test
    @DisplayName("요약: 종류별 열 · balance = 그 달 합 · closingBalance = 누적, 그 달 원장이 없어도 누적 ≠ 0 이면 넣고 둘 다 0 이면 뺀다")
    void summary() throws Exception {
        fx.ledger(emitterCo, "CHARGE", 1000, "2001-01");
        fx.ledger(emitterCo, "CHARGE", 500, "2001-02");
        fx.ledger(emitterCo, "RECEIPT", -300, "2001-02");
        fx.ledger(emitterCo, "ADJUST", 7, "2001-02");
        fx.ledger(transporterCo, "PAYABLE", -400, "2001-02");
        fx.ledger(transporterCo, "PAYMENT", 400, "2001-02");    // 그 달 합 0, 누적 0 이지만 그 달 원장이 있다
        fx.ledger(processorCo, "PAYABLE", -900, "2001-01");     // 그 달 원장 없음, 누적 -900
        fx.ledger(otherEmitterCo, "CHARGE", 100, "2001-01");    // 그 달 원장 없음, 누적 0
        fx.ledger(otherEmitterCo, "RECEIPT", -100, "2001-01");
        fx.ledger(emitterCo, "CHARGE", 9999, "2001-03");        // 뒤 달은 누적에 들지 않는다

        String row = "$.rows[?(@.company.id == %d)].%s";
        perform(get("/api/settlements/2001-02/summary"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value("2001-02"))
                .andExpect(jsonPath("$.rows[*].company.id", contains((int) emitterCo, (int) transporterCo, (int) processorCo)))
                .andExpect(jsonPath(row, emitterCo, "charge").value(500))
                .andExpect(jsonPath(row, emitterCo, "received").value(-300))
                .andExpect(jsonPath(row, emitterCo, "adjust").value(7))
                .andExpect(jsonPath(row, emitterCo, "balance").value(207))
                .andExpect(jsonPath(row, emitterCo, "closingBalance").value(1207))
                .andExpect(jsonPath(row, transporterCo, "payable").value(-400))
                .andExpect(jsonPath(row, transporterCo, "paid").value(400))
                .andExpect(jsonPath(row, transporterCo, "closingBalance").value(0))
                .andExpect(jsonPath(row, processorCo, "payable").value(0))
                .andExpect(jsonPath(row, processorCo, "netKg").value(0.0))
                .andExpect(jsonPath(row, processorCo, "balance").value(0))
                .andExpect(jsonPath(row, processorCo, "closingBalance").value(-900))
                .andExpect(jsonPath("$.totals.charge").value(500))
                .andExpect(jsonPath("$.totals.payable").value(-400))
                .andExpect(jsonPath("$.totals.platformMargin").value(100));
        expectCode(perform(get("/api/settlements/2001-2/summary"), admin, null), 400, "INVALID_INPUT");
    }

    // ───────────────────────── 지급 · 입금 · 조정 ─────────────────────────

    @Nested
    class Money {

        @Test
        @DisplayName("지급: 원장 PAYMENT +, 스냅샷도 함께, 같은 키 · 같은 본문(필드 순서 · 100.0 표기만 다름)은 replayed = true 로 같은 응답")
        void payAndReplay() throws Exception {
            fx.ledger(transporterCo, "PAYABLE", -1000, "2001-01");
            fx.ledger(processorCo, "PAYABLE", -500, "2001-01");
            String key = fx.key("pay");
            String first = money("payments", key, "[{\"companyId\":" + transporterCo + ",\"amount\":600,\"memo\":\"운반비\"},{\"companyId\":" + processorCo + ",\"amount\":500}]")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ledgerIds", hasSize(2)))
                    .andExpect(jsonPath("$.replayed").value(false))
                    .andReturn().getResponse().getContentAsString();
            List<Integer> ids = JsonPath.read(first, "$.ledgerIds");

            money("payments", key, "[{\"memo\":\"운반비\",\"amount\":600.0,\"companyId\":" + transporterCo + "},{\"companyId\":" + processorCo + ",\"amount\":500,\"memo\":null}]")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ledgerIds", is(ids)))
                    .andExpect(jsonPath("$.replayed").value(true));

            assertThat(fx.ledgerRows(transporterCo)).isEqualTo(2);
            assertThat(fx.snapshot(transporterCo)).isEqualTo(-400).isEqualTo(fx.ledgerSum(transporterCo));
            assertThat(fx.snapshot(processorCo)).isZero();
            perform(get("/api/settlements/ledger?type=PAYMENT&companyId=" + transporterCo), admin, null)
                    .andExpect(jsonPath("$.items[0].id").value(ids.get(0)))
                    .andExpect(jsonPath("$.items[0].amount").value(600))
                    .andExpect(jsonPath("$.items[0].memo").value("운반비"))
                    .andExpect(jsonPath("$.items[0].period").value("2001-02"));
        }

        @Test
        @DisplayName("같은 키로 금액 · 기간 · 종류가 다르면 409 IDEMPOTENCY_KEY_REUSED (OVERPAYMENT 보다 먼저), 키는 대소문자를 구분한다")
        void keyReused() throws Exception {
            fx.ledger(transporterCo, "PAYABLE", -1000, "2001-01");
            String key = fx.key("reuse");
            money("payments", key, one(transporterCo, "100")).andExpect(status().isOk());

            expectCode(money("payments", key, one(transporterCo, "101")), 409, "IDEMPOTENCY_KEY_REUSED");
            expectCode(money("payments", key, one(transporterCo, "999999")), 409, "IDEMPOTENCY_KEY_REUSED");
            expectCode(perform(post("/api/settlements/2001-03/payments").header("Idempotency-Key", key), admin,
                    "{\"items\":" + one(transporterCo, "100") + "}"), 409, "IDEMPOTENCY_KEY_REUSED");
            expectCode(adjustment(key, transporterCo, "100", "2001-02", "조정"), 409, "IDEMPOTENCY_KEY_REUSED");
            assertThat(fx.ledgerRows(transporterCo)).isEqualTo(2);

            money("payments", key.toUpperCase() + "X", one(transporterCo, "100")).andExpect(jsonPath("$.replayed").value(false));
        }

        @Test
        @DisplayName("OVERPAYMENT: 줄 돈 · 낼 돈을 딱 맞게는 되고 1원이라도 넘으면 409, 한 요청에 같은 회사가 두 번이면 합쳐서 본다")
        void overpayment() throws Exception {
            fx.ledger(transporterCo, "PAYABLE", -1000, "2001-01");
            fx.ledger(emitterCo, "CHARGE", 1000, "2001-01");

            expectCode(money("payments", fx.key("o1"), one(transporterCo, "1001")), 409, "OVERPAYMENT");
            expectCode(money("payments", fx.key("o2"), "[" + item(transporterCo, "600") + "," + item(transporterCo, "401") + "]"), 409, "OVERPAYMENT");
            money("payments", fx.key("o3"), "[" + item(transporterCo, "600") + "," + item(transporterCo, "400") + "]").andExpect(status().isOk());
            expectCode(money("payments", fx.key("o4"), one(transporterCo, "1")), 409, "OVERPAYMENT"); // 이제 줄 돈이 없다
            expectCode(money("payments", fx.key("o5"), one(processorCo, "1")), 409, "OVERPAYMENT");   // 원장이 아예 없다

            expectCode(money("receipts", fx.key("o6"), one(emitterCo, "1001")), 409, "OVERPAYMENT");
            money("receipts", fx.key("o7"), one(emitterCo, "1000")).andExpect(status().isOk());
            perform(get("/api/settlements/ledger?type=RECEIPT&companyId=" + emitterCo), admin, null)
                    .andExpect(jsonPath("$.items[*].amount", contains(-1000)));
            assertThat(fx.snapshot(emitterCo)).isZero();
        }

        @Test
        @DisplayName("400: 키 없음 · 너무 긴 키 · 빈 items · 0원 · 소수 · 역할이 다른 회사 · 없는 회사 · 기간 형식")
        void badRequests() throws Exception {
            fx.ledger(transporterCo, "PAYABLE", -1000, "2001-01");
            String ok = "{\"items\":" + one(transporterCo, "1") + "}";
            expectCode(perform(post("/api/settlements/2001-02/payments"), admin, ok), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/settlements/2001-02/receipts"), admin, ok), 400, "INVALID_INPUT");
            expectCode(money("payments", " ", one(transporterCo, "1")), 400, "INVALID_INPUT");
            expectCode(money("payments", "k".repeat(101), one(transporterCo, "1")), 400, "INVALID_INPUT");
            String key = fx.key("bad");
            expectCode(perform(post("/api/settlements/2001-02/payments").header("Idempotency-Key", key), admin, "{}"), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/settlements/2001-13/payments").header("Idempotency-Key", key), admin, ok), 400, "INVALID_INPUT");
            for (String items : List.of("[]", "[null]", one(transporterCo, "0"), one(transporterCo, "-1"), one(transporterCo, "1.5"),
                    one(transporterCo, "null"), one(emitterCo, "1"), one(999999999, "1"), "[{\"amount\":1}]")) {
                expectCode(money("payments", key, items), 400, "INVALID_INPUT");
            }
            expectCode(money("receipts", key, one(transporterCo, "1")), 400, "INVALID_INPUT");
            expectCode(money("payments", key, "{"), 400, "MALFORMED_REQUEST");
            assertThat(fx.ledgerRows(transporterCo)).isEqualTo(1);
        }

        @Test
        @DisplayName("조정: 201, 부호 그대로 · 잔액 한도 없음, 같은 키 재요청도 201 replayed, 0원 · memo 없음 · 키 없음은 400")
        void adjust() throws Exception {
            String key = fx.key("adj");
            String first = adjustment(key, emitterCo, "-5000", "2001-02", "단가 정정")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.ledgerIds", hasSize(1)))
                    .andExpect(jsonPath("$.replayed").value(false))
                    .andReturn().getResponse().getContentAsString();
            List<Integer> ids = JsonPath.read(first, "$.ledgerIds");
            adjustment(key, emitterCo, "-5000", "2001-02", "단가 정정")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.ledgerIds", is(ids)))
                    .andExpect(jsonPath("$.replayed").value(true));
            assertThat(fx.ledgerSum(emitterCo)).isEqualTo(-5000);
            assertThat(fx.snapshot(emitterCo)).isEqualTo(-5000);

            String other = fx.key("adj2");
            expectCode(adjustment(other, emitterCo, "0", "2001-02", "x"), 400, "INVALID_INPUT");
            expectCode(adjustment(other, emitterCo, "1", "2001-02", " "), 400, "INVALID_INPUT");
            expectCode(adjustment(other, emitterCo, "1", "2001-2", "x"), 400, "INVALID_INPUT");
            expectCode(adjustment(other, 999999999, "1", "2001-02", "x"), 400, "INVALID_INPUT");
            expectCode(perform(post("/api/settlements/adjustments"), admin,
                    "{\"companyId\":" + emitterCo + ",\"amount\":1,\"period\":\"2001-02\",\"memo\":\"x\"}"), 400, "INVALID_INPUT");
        }
    }

    // ───────────────────────── 대사 ─────────────────────────

    @Test
    @DisplayName("대사: 값이 다름 · 스냅샷 없음 · 원장 없는 스냅샷을 모두 찾아 원장 기준으로 고치고, 다시 돌리면 불일치 0")
    void reconcile() throws Exception {
        fx.ledger(transporterCo, "PAYABLE", -350000, "2001-01");
        fx.ledger(emitterCo, "CHARGE", 1000, "2001-01");
        fx.ledger(processorCo, "PAYABLE", -10, "2001-01"); // 일치
        jdbc.update("UPDATE settlement_balance SET balance = -300000 WHERE company_id = ?", transporterCo);
        jdbc.update("DELETE FROM settlement_balance WHERE company_id = ?", emitterCo);
        jdbc.update("INSERT INTO settlement_balance (company_id, balance, updated_at) VALUES (?, 77, NOW(6))", otherEmitterCo);

        String m = "$.mismatches[?(@.companyId == %d)].%s";
        perform(post("/api/settlements/reconcile"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checked").value(greaterThanOrEqualTo(4)))
                .andExpect(jsonPath("$.mismatches[*].companyId", hasItems((int) transporterCo, (int) emitterCo, (int) otherEmitterCo)))
                .andExpect(jsonPath("$.mismatches[*].companyId", not(hasItem((int) processorCo))))
                .andExpect(jsonPath(m, transporterCo, "ledgerSum").value(-350000))
                .andExpect(jsonPath(m, transporterCo, "snapshot").value(-300000))
                .andExpect(jsonPath(m, transporterCo, "fixed").value(true))
                .andExpect(jsonPath(m, emitterCo, "snapshot").value(0))
                .andExpect(jsonPath(m, otherEmitterCo, "ledgerSum").value(0));
        assertThat(fx.snapshot(transporterCo)).isEqualTo(-350000);
        assertThat(fx.snapshot(emitterCo)).isEqualTo(1000);
        assertThat(fx.snapshot(otherEmitterCo)).isZero();
        perform(post("/api/settlements/reconcile"), admin, null).andExpect(jsonPath("$.mismatches", empty()));
    }

    // ───────────────────────── helpers ─────────────────────────

    private ResultActions money(String kind, String key, String items) throws Exception {
        return perform(post("/api/settlements/2001-02/" + kind).header("Idempotency-Key", key), admin, "{\"items\":" + items + "}");
    }

    private ResultActions adjustment(String key, long companyId, String amount, String period, String memo) throws Exception {
        return perform(post("/api/settlements/adjustments").header("Idempotency-Key", key), admin, "{\"companyId\":" + companyId
                + ",\"amount\":" + amount + ",\"period\":\"" + period + "\",\"memo\":\"" + memo + "\"}");
    }

    private static String one(long companyId, String amount) {
        return "[" + item(companyId, amount) + "]";
    }

    private static String item(long companyId, String amount) {
        return "{\"companyId\":" + companyId + ",\"amount\":" + amount + "}";
    }

    private String price(String role, String price, String validFrom) {
        return "{\"wasteTypeId\":" + fx.wasteTypeId + ",\"partyRole\":\"" + role + "\",\"pricePerTon\":" + price + ",\"validFrom\":\"" + validFrom + "\"}";
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(request);
    }

    private static void expectCode(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private String token(User user) {
        return jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }

    private User staff(Role role, long companyId) {
        User user = User.createUser("w5-" + companyId + "@test.com", "hash", "정산담당");
        user.setRole(role);
        user.setCompanyId(companyId);
        return userRepository.saveAndFlush(user);
    }
}

package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 계근 대사 잡 (계약 §3)과 불일치 → 클레임 → 원장 전체 흐름. Spring Batch 가 묶음마다 커밋하므로 롤백 테스트가 아니다: 만든 행은 끝에 지운다.
 * 2002년 기간과 새 회사를 써서 시드 · 다른 테스트와 섞이지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DiscrepancyRunTest {

    private static final String PERIOD = "2002-05";
    private static final LocalDateTime MID = LocalDateTime.of(2002, 5, 15, 0, 0);

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;

    private SettlementFixture fx;
    private long emitter, transporter, processor;
    private String admin, staff;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        fx.period(PERIOD);
        emitter = fx.company("EMITTER");
        transporter = fx.company("TRANSPORTER");
        processor = fx.company("PROCESSOR");
        staff = jwt.createAccessToken(fx.staff("EMITTER_STAFF", emitter), Role.EMITTER_STAFF, emitter);
        User user = userRepository.findByEmail("admin@recycle.com").orElseThrow();
        admin = jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    @Test
    @DisplayName("실행: 방식마다 1행 · 기준선 저장, KST 월 경계와 대상 조건, 재실행은 rerun = true 이고 행이 그대로")
    void runTwice() throws Exception {
        history(20);                                                                     // 4월: 기준 구간 (CL 0.01, UCL 0.0632)
        long spike = weigh(1000, 1200, MID);                                             // FIXED + Rule 1
        long small = weigh(1000, 1080, MID.plusHours(1));                                // Rule 1 만
        long edge = weigh(1000, 1100, LocalDateTime.of(2002, 5, 1, 0, 0));               // 첫 순간 포함. 정확히 10% 는 FIXED 가 아니다
        weigh(1000, 1900, LocalDateTime.of(2002, 6, 1, 0, 0));                           // 다음 달
        fx.weighed(emitter, transporter, processor, 1000, 1900, MID, "REJECTED");        // 대상 아님
        fx.weighed(emitter, transporter, processor, 0, 1900, MID, "RECEIVED");
        long received = fx.weighed(emitter, transporter, processor, 1000, 1010, MID.plusHours(2), "RECEIVED"); // 정상, 대상에는 들어간다

        int first = JsonPath.read(run().andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.period").value(PERIOD)).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.manifestCount").value(4)).andExpect(jsonPath("$.discrepancyCount").value(4))
                .andExpect(jsonPath("$.rerun").value(false))
                .andReturn().getResponse().getContentAsString(), "$.runId");
        assertThat(rows()).containsExactlyInAnyOrder(spike + " FIXED 0.2000 OPEN", spike + " SPC_RULE1 0.2000 OPEN",
                small + " SPC_RULE1 0.0800 OPEN", edge + " SPC_RULE1 0.1000 OPEN");
        assertThat(rows()).noneMatch(r -> r.startsWith(received + " "));
        assertThat(jdbc.queryForMap("SELECT baseline_n, CAST(center_line AS CHAR) cl, CAST(sigma AS CHAR) s, CAST(ucl AS CHAR) u FROM spc_baseline WHERE generator_id = ?", emitter))
                .isEqualTo(Map.of("baseline_n", 20, "cl", "0.01000000", "s", "0.01773050", "u", "0.06319150"));
        List<Map<String, Object>> before = table();

        jdbc.update("UPDATE spc_baseline SET ucl = 9 WHERE generator_id = ?", emitter); // 다시 계산해 덮어쓰는지 본다
        run().andExpect(status().isOk()).andExpect(jsonPath("$.runId", greaterThan(first)))
                .andExpect(jsonPath("$.manifestCount").value(4)).andExpect(jsonPath("$.discrepancyCount").value(4))
                .andExpect(jsonPath("$.rerun").value(true));
        assertThat(table()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT CAST(ucl AS CHAR) FROM spc_baseline WHERE generator_id = ?", String.class, emitter)).isEqualTo("0.06319150");

        mockMvc.perform(get("/api/discrepancies/runs?period=" + PERIOD).header("Authorization", "Bearer " + admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].status", contains("COMPLETED", "COMPLETED"))).andExpect(jsonPath("$[1].id").value(first))
                .andExpect(jsonPath("$[0].length()").value(9)).andExpect(jsonPath("$[0].period").value(PERIOD))
                .andExpect(jsonPath("$[0].startedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$[0].tolerance").value(0.1)).andExpect(jsonPath("$[0].baselineN").value(20))
                .andExpect(jsonPath("$[0].manifestCount").value(4)).andExpect(jsonPath("$[0].discrepancyCount").value(4))
                .andExpect(jsonPath("$[0].finishedAt", endsWith("+09:00")));
    }

    @Test
    @DisplayName("기준 건수가 모자라면(19건) FIXED 만, 20건째가 들어온 뒤 다시 돌리면 SPC 행이 추가된다")
    void baselineAppearsLater() throws Exception {
        history(18);
        long spike = weigh(1000, 1300, MID);
        run().andExpect(jsonPath("$.discrepancyCount").value(1));
        assertThat(rows()).containsExactly(spike + " FIXED 0.3000 OPEN");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spc_baseline WHERE generator_id = ?", Integer.class, emitter)).isZero();

        weigh(1000, 1000, MID.plusHours(1)); // 20건째: 큰 값도 기준 구간에 들어가 한계가 넓어지지만 그래도 넘는다
        run().andExpect(jsonPath("$.discrepancyCount").value(2));
        assertThat(rows()).containsExactlyInAnyOrder(spike + " FIXED 0.3000 OPEN", spike + " SPC_RULE1 0.3000 OPEN");
    }

    @Test
    @DisplayName("재실행: 판정에서 빠진 행도 지우지 않고, 상태를 바꾼 행도 그대로 둔다")
    void rerunKeepsExistingRows() throws Exception {
        long a = weigh(1000, 1200, MID), b = weigh(1000, 1200, MID.plusHours(1));
        run().andExpect(jsonPath("$.discrepancyCount").value(2));
        jdbc.update("UPDATE weighing SET net_kg = 1000 WHERE manifest_id = ?", a);
        jdbc.update("UPDATE weighing_discrepancy SET status = 'DISMISSED' WHERE manifest_id = ?", b);
        run().andExpect(jsonPath("$.discrepancyCount").value(2));
        assertThat(rows()).containsExactlyInAnyOrder(a + " FIXED 0.2000 OPEN", b + " FIXED 0.2000 DISMISSED");
    }

    @Test
    @DisplayName("묶음(100건)보다 많고 배출자가 여럿이어도 모두 한 번씩 판정한다")
    void moreThanOneChunk() throws Exception {
        long other = fx.company("EMITTER");
        for (int i = 0; i < 130; i++) {
            weigh(1000, 1200, MID.plusMinutes(i));
            fx.weighed(other, transporter, processor, 1000, 1000, MID.plusMinutes(i), "PROCESSED");
        }
        run().andExpect(jsonPath("$.manifestCount").value(260)).andExpect(jsonPath("$.discrepancyCount").value(130)); // σ = 0, 모두 CL 위 → SPC 없음
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spc_baseline WHERE generator_id IN (?, ?)", Integer.class, emitter, other)).isEqualTo(2);
    }

    @Test
    @DisplayName("신고량을 0.1kg 로 잘못 적은 인계서가 있어도 잡은 끝난다 (오차율은 저장 한계에서 자른다)")
    void hugeErrorRate() throws Exception {
        long typo = weigh(0.1, 15000, MID);
        run().andExpect(status().isOk());
        assertThat(rows()).containsExactly(typo + " FIXED 99999.9999 OPEN");
    }

    @Test
    @DisplayName("대상이 없는 달도 COMPLETED 0건")
    void emptyMonth() throws Exception {
        run().andExpect(status().isOk()).andExpect(jsonPath("$.manifestCount").value(0)).andExpect(jsonPath("$.discrepancyCount").value(0));
    }

    @Test
    @DisplayName("RUNNING 이면 409 DISCREPANCY_RUNNING, 30분 넘은 RUNNING 은 FAILED 로 닫고 넘겨받는다")
    void alreadyRunning() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        jdbc.update("INSERT INTO discrepancy_run (period, status, tolerance, baseline_n, manifest_count, discrepancy_count, started_at) VALUES (?, 'RUNNING', 0.1, 20, 0, 0, ?)",
                PERIOD, now.minusMinutes(29));
        run().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DISCREPANCY_RUNNING"));

        jdbc.update("UPDATE discrepancy_run SET started_at = ? WHERE period = ?", now.minusMinutes(31), PERIOD);
        run().andExpect(status().isOk()).andExpect(jsonPath("$.rerun").value(true));
        assertThat(jdbc.queryForList("SELECT status FROM discrepancy_run WHERE period = ? ORDER BY run_id", String.class, PERIOD)).containsExactly("FAILED", "COMPLETED");
    }

    @Test
    @DisplayName("도중에 실패하면 500 · FAILED 이고 커밋된 묶음만 남는다. 다시 돌리면 나머지만 더하고 중복은 0")
    void failureThenRerun() throws Exception {
        List<Long> manifests = new ArrayList<>();
        for (int i = 0; i < 250; i++) manifests.add(weigh(1000, 1200, MID.plusMinutes(i)));
        String trigger = failOn(manifests.get(150));
        try {
            run().andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SERVER_ERROR"));
        } finally {
            jdbc.execute("DROP TRIGGER " + trigger);
        }
        List<Map<String, Object>> partial = table();
        assertThat(partial).hasSize(100);
        assertThat(jdbc.queryForMap("SELECT status, manifest_count, discrepancy_count FROM discrepancy_run WHERE period = ?", PERIOD))
                .isEqualTo(Map.of("status", "FAILED", "manifest_count", 250, "discrepancy_count", 100));

        run().andExpect(status().isOk()).andExpect(jsonPath("$.discrepancyCount").value(250)).andExpect(jsonPath("$.rerun").value(true));
        assertThat(table()).hasSize(250).containsAll(partial);
    }

    @RepeatedTest(3)
    @DisplayName("같은 달을 동시에 두 번 실행해도 행은 한 번만: 한쪽은 200, 다른 쪽은 409 이거나 뒤이은 재실행 200")
    void concurrentRuns() throws Exception {
        for (int i = 0; i < 30; i++) weigh(1000, 1200, MID.plusMinutes(i));
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return run().andReturn().getResponse().getStatus();
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) statuses.add(f.get());
            assertThat(statuses).contains(200).allMatch(s -> s == 200 || s == 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows()).hasSize(30);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM discrepancy_run WHERE period = ? AND status = 'RUNNING'", Integer.class, PERIOD)).isZero();
    }

    @Test
    @DisplayName("전체 흐름: 대사 → 클레임 → (정산 전 409) → 월 정산 → 수락 → ADJUST → 원장 대사 불일치 0, 그 뒤 새로 걸린 행은 바로 RESOLVED")
    void endToEnd() throws Exception {
        for (String role : List.of("EMITTER", "TRANSPORTER", "PROCESSOR")) fx.price(role, role.equals("EMITTER") ? 180000 : 50000, LocalDate.of(2002, 1, 1));
        history(18);
        long m = weigh(1000, 1200, MID);
        run().andExpect(jsonPath("$.discrepancyCount").value(1));
        int d = JsonPath.read(call(get("/api/discrepancies?period=" + PERIOD), staff, null).andReturn().getResponse().getContentAsString(), "$.items[0].id");
        int c = JsonPath.read(call(post("/api/claims"), staff, "{\"discrepancyId\":" + d + ",\"claimedKg\":1000,\"reason\":\"공차 오류\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        call(post("/api/claims/" + c + "/accept"), admin, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_SETTLED"));

        call(post("/api/settlements/" + PERIOD + "/run"), admin, null).andExpect(status().isOk()).andExpect(jsonPath("$.manifestCount").value(1));
        assertThat(fx.ledgerSum(emitter)).isEqualTo(216000);
        call(post("/api/claims/" + c + "/accept"), admin, "{\"memo\":\"확인\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.settlementPeriod").value(PERIOD)).andExpect(jsonPath("$.expectedSettlementPeriod").value(PERIOD))
                .andExpect(jsonPath("$.expectedAdjustAmount").value(-36000)).andExpect(jsonPath("$.adjustLedgerId").isNumber());
        assertThat(fx.ledgerSum(emitter)).isEqualTo(180000).isEqualTo(fx.snapshot(emitter)); // 처음부터 1000kg 로 정산한 것과 같다
        call(post("/api/settlements/reconcile"), admin, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.mismatches[?(@.companyId == " + emitter + ")]", empty()));
        call(get("/api/settlements/ledger?companyId=" + emitter + "&type=ADJUST"), admin, null)
                .andExpect(jsonPath("$.items[*].amount", contains(-36000))).andExpect(jsonPath("$.items[0].period").value(PERIOD));

        weigh(1000, 1000, MID.plusHours(1)); // 20건째 → 이제 SPC 로도 걸린다. 이미 조정한 인계서라 다시 클레임할 수 없어야 한다
        run().andExpect(jsonPath("$.discrepancyCount").value(2));
        assertThat(rows()).containsExactlyInAnyOrder(m + " FIXED 0.2000 RESOLVED", m + " SPC_RULE1 0.2000 RESOLVED");
    }

    // ───────────────────────── helpers ─────────────────────────

    /** 4월에 오차율 0.00 · 0.02 를 번갈아 count 건 (CL 0.01). */
    private void history(int count) {
        for (int i = 0; i < count; i++) weigh(1000, i % 2 == 0 ? 1000 : 1020, LocalDateTime.of(2002, 4, 1, 0, 0).plusHours(i));
    }

    private long weigh(double declaredKg, double netKg, LocalDateTime at) {
        return fx.weighed(emitter, transporter, processor, declaredKg, netKg, at, "PROCESSED");
    }

    /** 이 인계서의 불일치를 넣으면 DB 가 오류를 내게 한다 (묶음 도중 실패). */
    private String failOn(long manifestId) {
        String name = "test_fail_" + manifestId;
        jdbc.execute("CREATE TRIGGER " + name + " BEFORE INSERT ON weighing_discrepancy FOR EACH ROW BEGIN "
                + "IF NEW.manifest_id = " + manifestId + " THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'injected'; END IF; END");
        return name;
    }

    private ResultActions run() throws Exception {
        return call(post("/api/discrepancies/runs?period=" + PERIOD), admin, null);
    }

    private ResultActions call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(request);
    }

    private List<Map<String, Object>> table() {
        return jdbc.queryForList("SELECT * FROM weighing_discrepancy WHERE period = ? ORDER BY discrepancy_id", PERIOD);
    }

    private List<String> rows() {
        return jdbc.queryForList("SELECT CONCAT(manifest_id, ' ', method, ' ', error_rate, ' ', status) FROM weighing_discrepancy WHERE period = ?", String.class, PERIOD);
    }
}

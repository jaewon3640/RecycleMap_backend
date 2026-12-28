package com.example.RecycleProject;

import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 월 정산 잡 (계약 §2, §2b-4). Spring Batch 가 묶음마다 커밋하므로 롤백 테스트가 아니다: 만든 행은 끝에 지운다.
 * 2001-03 기간과 새 회사 · 폐기물 종류를 써서 시드와 섞이지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SettlementRunTest {

    private static final String PERIOD = "2001-03";
    private static final LocalDateTime MID = LocalDateTime.of(2001, 3, 15, 12, 0);

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;

    private SettlementFixture fx;
    private long emitter, transporter, processor;
    private String admin;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        fx.period(PERIOD);
        emitter = fx.company("EMITTER");
        transporter = fx.company("TRANSPORTER");
        processor = fx.company("PROCESSOR");
        User user = userRepository.findByEmail("admin@recycle.com").orElseThrow();
        admin = jwt.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    @Test
    @DisplayName("실행: 인계서마다 3행 · 반올림 · 스냅샷, KST 월 경계, 재실행은 rerun = true 이고 원장 행이 그대로")
    void runTwice() throws Exception {
        prices(LocalDate.of(2001, 1, 1));
        fx.processed(emitter, transporter, processor, 1234.5, LocalDateTime.of(2001, 3, 1, 0, 0));              // 첫 순간 포함
        fx.processed(emitter, transporter, processor, 1000.0, LocalDateTime.of(2001, 3, 31, 23, 59, 59, 999_999_000));
        fx.processed(emitter, transporter, processor, 5000.0, LocalDateTime.of(2001, 2, 28, 23, 59, 59, 999_999_000)); // 앞 달
        fx.processed(emitter, transporter, processor, 5000.0, LocalDateTime.of(2001, 4, 1, 0, 0));              // 뒤 달

        run().andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value(PERIOD))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.manifestCount").value(2))
                .andExpect(jsonPath("$.ledgerCount").value(6))
                .andExpect(jsonPath("$.skipped", empty()))
                .andExpect(jsonPath("$.rerun").value(false))
                .andExpect(jsonPath("$.elapsedMs").isNumber());
        // 1234.5kg × 77,777원/톤 = 96015.7065 → 96016, + 1000kg = 77777
        assertThat(fx.ledgerSum(emitter)).isEqualTo(96016 + 77777);
        assertThat(fx.ledgerSum(transporter)).isEqualTo(-(24690 + 20000));
        assertThat(fx.ledgerSum(processor)).isEqualTo(-(37035 + 30000));
        List<Long> ids = ledgerIds();

        run().andExpect(status().isOk())
                .andExpect(jsonPath("$.manifestCount").value(2))
                .andExpect(jsonPath("$.ledgerCount").value(6))
                .andExpect(jsonPath("$.rerun").value(true));
        assertThat(ledgerIds()).isEqualTo(ids);
        for (long company : List.of(emitter, transporter, processor)) {
            assertThat(fx.snapshot(company)).isEqualTo(fx.ledgerSum(company));
        }

        get("/api/settlements/runs", "$[?(@.period == '" + PERIOD + "')].status", contains("DONE"));
        get("/api/settlements/runs", "$[?(@.period == '" + PERIOD + "')].manifestCount", contains(2));
        String row = "$.rows[?(@.company.id == " + transporter + ")]";
        get("/api/settlements/" + PERIOD + "/summary", row + ".netKg", contains(2234.5));
        get("/api/settlements/" + PERIOD + "/summary", row + ".payable", contains(-44690));
    }

    @Test
    @DisplayName("단가 없음 → skipped, 단가를 넣고 재실행하면 그 건과 새로 처리된 건만 추가, 이미 정산된 건은 단가가 바뀌어도 그대로")
    void rerunAddsOnlyUnsettled() throws Exception {
        prices(LocalDate.of(2001, 3, 10));
        long early = fx.processed(emitter, transporter, processor, 1000.0, LocalDateTime.of(2001, 3, 9, 23, 0)); // 단가 시작 전날
        fx.processed(emitter, transporter, processor, 1000.0, LocalDateTime.of(2001, 3, 10, 0, 0));              // 시작 당일

        run().andExpect(jsonPath("$.manifestCount").value(1))
                .andExpect(jsonPath("$.ledgerCount").value(3))
                .andExpect(jsonPath("$.skipped", hasSize(1)))
                .andExpect(jsonPath("$.skipped[0].manifestId").value(early))
                .andExpect(jsonPath("$.skipped[0].reason").value("NO_UNIT_PRICE"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM settlement_ledger WHERE manifest_id = ?", Integer.class, early)).isZero();
        List<Long> before = ledgerIds();

        for (String role : List.of("EMITTER", "TRANSPORTER", "PROCESSOR")) {
            fx.price(role, 100, LocalDate.of(2001, 3, 1));   // 빠졌던 건의 단가
            fx.price(role, 999999, LocalDate.of(2001, 3, 11)); // 앞으로의 새 단가
        }
        jdbc.update("UPDATE unit_price SET price_per_ton = 1 WHERE waste_type_id = ? AND valid_from = '2001-03-10'", fx.wasteTypeId);
        fx.processed(emitter, transporter, processor, 1000.0, MID);

        run().andExpect(jsonPath("$.manifestCount").value(3))
                .andExpect(jsonPath("$.ledgerCount").value(9))
                .andExpect(jsonPath("$.skipped", empty()))
                .andExpect(jsonPath("$.rerun").value(true));
        assertThat(ledgerIds()).containsAll(before).hasSize(9);
        assertThat(fx.ledgerSum(emitter)).isEqualTo(77777 + 100 + 999999); // 첫 건은 옛 단가 77777 그대로
        assertThat(fx.snapshot(emitter)).isEqualTo(fx.ledgerSum(emitter));
    }

    @Test
    @DisplayName("묶음(500건)보다 많아도 모두 한 번씩 정산된다")
    void moreThanOneChunk() throws Exception {
        prices(LocalDate.of(2001, 1, 1));
        fx.copies(fx.processed(emitter, transporter, processor, 100.0, MID), 500);
        run().andExpect(jsonPath("$.manifestCount").value(501)).andExpect(jsonPath("$.ledgerCount").value(1503));
        assertThat(fx.snapshot(emitter)).isEqualTo(501L * 7778).isEqualTo(fx.ledgerSum(emitter));
    }

    @Test
    @DisplayName("대상이 없는 달도 DONE 0건, 미래 달 · 형식 오류는 400")
    void emptyAndInvalid() throws Exception {
        run().andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE")).andExpect(jsonPath("$.manifestCount").value(0));
        String next = YearMonth.now(ZoneId.of("Asia/Seoul")).plusMonths(1).toString();
        for (String bad : List.of(next, "2001-13")) {
            mockMvc.perform(post("/api/settlements/" + bad + "/run").header("Authorization", "Bearer " + admin))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }

    @Test
    @DisplayName("RUNNING 이면 409 SETTLEMENT_RUNNING, 30분 넘게 RUNNING 이면 도중에 꺼진 것으로 보고 넘겨받는다")
    void alreadyRunning() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        jdbc.update("INSERT INTO settlement_run (period, status, manifest_count, started_at) VALUES (?, 'RUNNING', 0, ?)", PERIOD, now);
        run().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SETTLEMENT_RUNNING"));

        jdbc.update("UPDATE settlement_run SET started_at = ? WHERE period = ?", now.minusMinutes(31), PERIOD);
        run().andExpect(status().isOk()).andExpect(jsonPath("$.rerun").value(true));
    }

    @Test
    @DisplayName("잡이 실패하면 500 이고 FAILED 로 남으며(RUNNING 에 갇히지 않음) 원장 · 스냅샷은 비어 있다. 원인을 고치고 다시 돌리면 DONE")
    void failureThenRerun() throws Exception {
        prices(LocalDate.of(2001, 1, 1));
        jdbc.update("UPDATE unit_price SET price_per_ton = 9000000000000000000 WHERE waste_type_id = ?", fx.wasteTypeId); // 금액이 long 을 넘는다
        fx.processed(emitter, transporter, processor, 5000.0, MID);

        run().andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SERVER_ERROR"));
        get("/api/settlements/runs", "$[?(@.period == '" + PERIOD + "')].status", contains("FAILED"));
        assertThat(fx.ledgerRows(emitter)).isZero();
        assertThat(fx.snapshot(emitter)).isNull();

        jdbc.update("UPDATE unit_price SET price_per_ton = 1000 WHERE waste_type_id = ?", fx.wasteTypeId);
        run().andExpect(status().isOk()).andExpect(jsonPath("$.ledgerCount").value(3));
        assertThat(fx.snapshot(emitter)).isEqualTo(5000);
    }

    @RepeatedTest(3)
    @DisplayName("같은 달을 동시에 두 번 실행해도 원장은 한 번만: 한쪽은 200, 다른 쪽은 409 이거나 뒤이은 재실행 200")
    void concurrentRuns() throws Exception {
        prices(LocalDate.of(2001, 1, 1));
        for (int i = 0; i < 20; i++) fx.processed(emitter, transporter, processor, 100.0, MID);
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return run().andReturn().getResponse().getStatus();
                }));
            }
            for (Future<Integer> f : futures) statuses.add(f.get());
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).contains(200).allMatch(s -> s == 200 || s == 409);
        assertThat(fx.ledgerRows(emitter)).isEqualTo(20);
        assertThat(fx.snapshot(emitter)).isEqualTo(fx.ledgerSum(emitter));
    }

    private void prices(LocalDate validFrom) {
        fx.price("EMITTER", 77777, validFrom);
        fx.price("TRANSPORTER", 20000, validFrom);
        fx.price("PROCESSOR", 30000, validFrom);
    }

    private ResultActions run() throws Exception {
        return mockMvc.perform(post("/api/settlements/" + PERIOD + "/run").header("Authorization", "Bearer " + admin));
    }

    private void get(String url, String path, org.hamcrest.Matcher<?> matcher) throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url).header("Authorization", "Bearer " + admin))
                .andExpect(jsonPath(path, matcher));
    }

    private List<Long> ledgerIds() {
        return jdbc.queryForList("SELECT ledger_id FROM settlement_ledger WHERE company_id IN (?, ?, ?) ORDER BY ledger_id", Long.class,
                emitter, transporter, processor);
    }
}

package com.example.RecycleProject.experiment.settlement;

import com.example.RecycleProject.SettlementFixture;
import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.manifest.ManifestSettlementPort;
import com.example.RecycleProject.manifest.ProcessedManifest;
import com.example.RecycleProject.settlement.internal.domain.NewLedgerEntry;
import com.example.RecycleProject.settlement.internal.domain.PriceBook;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.BalanceSource;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.Mismatch;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.MoneyItem;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.MoneyRequest;
import com.example.RecycleProject.settlement.internal.repository.BalanceRepository;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import com.example.RecycleProject.settlement.internal.repository.UnitPriceRepository;
import com.example.RecycleProject.settlement.internal.service.LedgerWriter;
import com.example.RecycleProject.settlement.internal.service.MoneyService;
import com.example.RecycleProject.settlement.internal.service.MoneyService.Outcome;
import com.example.RecycleProject.settlement.internal.service.ReconcileService;
import com.example.RecycleProject.settlement.internal.service.SettlementQueryService;
import com.example.RecycleProject.settlement.internal.service.SettlementRunService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * W5 정산 실험 (docs/w5-settlement-experiments.md). ./gradlew settlementExperiment 로만 돈다 (태그 settlement-experiment, 일반 test 에서 빠짐).
 * 자기 회사 · 폐기물 종류를 만들어 쓰고 끝에 지운다. 결과: build/settlement/*.md
 */
@SpringBootTest(properties = "logging.level.com.example.RecycleProject=error") // 호출마다 찍는 로그(LogTrace)가 측정에 섞이지 않게
@Tag("settlement-experiment")
class SettlementExperimentTest {

    private static final int COMPANIES = 100;
    private static final int LEDGER_ROWS = 100_000;
    private static final YearMonth PERIOD = YearMonth.of(2001, 3);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;
    @Autowired private LedgerRepository ledgerRepository;
    @Autowired private BalanceRepository balanceRepository;
    @Autowired private UnitPriceRepository unitPriceRepository;
    @Autowired private CompanyQueryPort companyQueryPort;
    @Autowired private ManifestSettlementPort manifestPort;
    @Autowired private LedgerWriter ledgerWriter;
    @Autowired private MoneyService moneyService;
    @Autowired private ReconcileService reconcileService;
    @Autowired private SettlementRunService runService;

    private SettlementFixture fx;

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        fx.period(PERIOD.toString());
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    // ── 1 · 2 · 3단계: 원장 10만 건 ──────────────────────────────────────────

    @Test
    @DisplayName("원장 10만 건: 잔액 SUM(인덱스별) vs 스냅샷, 그리고 대사가 주입한 불일치를 100% 찾아 고친다")
    void balanceAndReconcile() throws IOException {
        List<Long> companies = new ArrayList<>();
        for (int i = 0; i < COMPANIES; i++) companies.add(fx.company("EMITTER"));
        generateLedger(companies.get(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM settlement_ledger", Integer.class)).as("다른 원장이 없는 스키마").isEqualTo(LEDGER_ROWS);
        long big = companies.get(0);   // 원장의 20%
        long small = companies.get(1); // 나머지를 고르게 나눈 회사
        jdbc.execute("ANALYZE TABLE settlement_ledger, settlement_balance");

        StringBuilder out = new StringBuilder("# 1 · 2단계 잔액 조회 (자동 생성)\n\n");
        out.append("MySQL ").append(jdbc.queryForObject("SELECT VERSION()", String.class))
                .append(" · 원장 ").append(LEDGER_ROWS).append("행 · 회사 ").append(COMPANIES)
                .append("곳 · 큰 회사 ").append(fx.ledgerRows(big)).append("행 · 작은 회사 ").append(fx.ledgerRows(small)).append("행\n\n");

        String noIndex = " IGNORE INDEX (idx_ledger_company, idx_ledger_company_period, idx_ledger_period)";
        String lookup = " FORCE INDEX (idx_ledger_company)";
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("SUM, 인덱스 없음", noIndex);
        sources.put("SUM, (company_id, ledger_id)", lookup);
        sources.put("SUM, (company_id, period, amount) 커버링", "");

        // 1) 회사 하나 — SQL 만
        Map<String, Runnable> one = new LinkedHashMap<>();
        Map<String, String> oneSql = new LinkedHashMap<>();
        for (long company : List.of(big, small)) {
            String who = company == big ? "큰 회사" : "작은 회사";
            sources.forEach((name, hint) -> oneSql.put(who + " · " + name,
                    "SELECT SUM(amount) FROM settlement_ledger" + hint + " WHERE company_id = " + company));
            oneSql.put(who + " · 스냅샷", "SELECT balance FROM settlement_balance WHERE company_id = " + company);
        }
        oneSql.forEach((name, sql) -> one.put(name, () -> jdbc.queryForObject(sql, Long.class)));
        out.append("## 회사 하나 (SQL)\n\n").append(table(measure(one, 5, 50)));

        // 2) 모든 회사 — SQL 만
        Map<String, String> allSql = new LinkedHashMap<>();
        sources.forEach((name, hint) -> allSql.put(name, "SELECT company_id, SUM(amount) FROM settlement_ledger" + hint + " GROUP BY company_id"));
        allSql.put("스냅샷", "SELECT company_id, balance FROM settlement_balance");
        Map<String, Runnable> all = new LinkedHashMap<>();
        allSql.forEach((name, sql) -> all.put(name, () -> jdbc.queryForList(sql)));
        out.append("\n## 모든 회사 (SQL)\n\n").append(table(measure(all, 5, 25)));

        // 3) 서비스 — 같은 코드에서 출처만 바꾼다 (회사 이름 조회 · DTO 변환 포함)
        AuthenticatedActor admin = new AuthenticatedActor(0L, Role.ADMIN, null);
        Map<String, Runnable> service = new LinkedHashMap<>();
        for (BalanceSource source : BalanceSource.values()) {
            SettlementQueryService query = new SettlementQueryService(ledgerRepository, balanceRepository, companyQueryPort, manifestPort, source);
            service.put("큰 회사 · " + source, () -> query.balances(big, admin));
            service.put("모든 회사 · " + source, () -> query.balances(null, admin));
        }
        out.append("\n## 서비스 메서드 balances()\n\n").append(table(measure(service, 5, 50)));

        out.append("\n## EXPLAIN ANALYZE\n\n");
        Map<String, String> plans = new LinkedHashMap<>(oneSql);
        plans.keySet().removeIf(k -> k.startsWith("작은"));
        allSql.forEach((name, sql) -> plans.put("모든 회사 · " + name, sql));
        plans.forEach((name, sql) -> {
            Map<String, Object> e = jdbc.queryForList("EXPLAIN " + sql).get(0);
            out.append("### ").append(name).append("\n\nEXPLAIN: type=").append(e.get("type")).append(", key=").append(e.get("key"))
                    .append(", rows=").append(e.get("rows")).append(", Extra=").append(e.get("Extra")).append("\n\n```\n")
                    .append(jdbc.queryForObject("EXPLAIN ANALYZE " + sql, String.class).strip()).append("\n```\n\n");
        });
        write("1-balance.md", out.toString());

        reconcileRounds(companies);
    }

    /** 재귀 CTE 로 한 문장에 10만 행: 5행 중 1행은 첫 회사, 나머지는 99곳에 고르게. 기간은 2001년 12개월. 스냅샷도 원장 합으로 만든다. */
    private void generateLedger(long firstCompany) {
        long start = System.nanoTime();
        jdbc.update("""
                INSERT /*+ SET_VAR(cte_max_recursion_depth = 1000000) */ INTO settlement_ledger (company_id, type, amount, period, created_at)
                WITH RECURSIVE n (i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ? - 1)
                SELECT ? + IF(i % 5 = 0, 0, 1 + (i DIV 5 * 4 + i % 5 - 1) % ?),
                       IF(i % 10 = 9, 'RECEIPT', 'CHARGE'), IF(i % 10 = 9, -1, 1) * (1000 + (i * 7919) % 99000),
                       CONCAT('2001-', LPAD(1 + (i * 13) DIV 5 % 12, 2, '0')), NOW(6)
                FROM n""", LEDGER_ROWS, firstCompany, COMPANIES - 1);
        jdbc.update("""
                INSERT INTO settlement_balance (company_id, balance, updated_at)
                SELECT company_id, SUM(amount), NOW(6) FROM settlement_ledger GROUP BY company_id""");
        System.out.printf("원장 %d행 생성 %d ms%n", LEDGER_ROWS, ms(start));
    }

    private void reconcileRounds(List<Long> companies) throws IOException {
        Random random = new Random(20261228);
        StringBuilder out = new StringBuilder("# 3단계 대사 (자동 생성)\n\n| 회차 | 주입 (값 바꿈 / 행 삭제) | 감지 | 놓침 | 잘못 잡음 | 수정 뒤 남은 불일치 | 시간 ms |\n|---:|---|---:|---:|---:|---:|---:|\n");
        assertThat(reconcileService.reconcile().mismatches()).as("주입 전 불일치 0").isEmpty();
        int injectedTotal = 0, detectedTotal = 0;
        for (int round = 1; round <= 10; round++) {
            List<Long> shuffled = new ArrayList<>(companies);
            java.util.Collections.shuffle(shuffled, random);
            Set<Long> injected = new HashSet<>(shuffled.subList(0, 1 + random.nextInt(COMPANIES / 2)));
            int deleted = 0;
            for (long id : injected) {
                if (random.nextInt(4) == 0) {
                    jdbc.update("DELETE FROM settlement_balance WHERE company_id = ?", id);
                    deleted++;
                } else { // 1원 차이도 넣는다
                    long delta = random.nextInt(3) == 0 ? 1 : 1 + random.nextInt(1_000_000);
                    jdbc.update("UPDATE settlement_balance SET balance = balance + ? WHERE company_id = ?", random.nextBoolean() ? delta : -delta, id);
                }
            }
            long start = System.nanoTime();
            SettlementDTO.ReconcileResult result = reconcileService.reconcile();
            long elapsed = ms(start);
            Set<Long> found = result.mismatches().stream().map(Mismatch::companyId).collect(Collectors.toSet());
            long missed = injected.stream().filter(id -> !found.contains(id)).count();
            long wrong = found.stream().filter(id -> !injected.contains(id)).count();
            int left = balanceRepository.findDifferences().size();
            out.append(String.format("| %d | %d (%d / %d) | %d | %d | %d | %d | %d |%n", round, injected.size(),
                    injected.size() - deleted, deleted, found.size(), missed, wrong, left, elapsed));
            injectedTotal += injected.size();
            detectedTotal += found.size();
            assertThat(found).isEqualTo(injected);
            assertThat(left).isZero();
        }
        out.append(String.format("%n합계: 주입 %d건, 감지 · 수정 %d건%n", injectedTotal, detectedTotal));
        write("3-reconcile.md", out.toString());
    }

    // ── 4단계: 멱등성 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("같은 키를 차례로 2번, 동시에 8번(50회) 보내도 원장은 1건씩만 는다. 키가 매번 다르면 보낸 만큼 는다")
    void idempotency() throws Exception {
        int rounds = 50, threads = 8;
        long company = fx.company("TRANSPORTER");
        fx.ledger(company, "PAYABLE", -1_000_000_000, "2001-01");
        MoneyRequest body = new MoneyRequest(List.of(new MoneyItem(company, BigDecimal.valueOf(1000), "실험")));

        int before = fx.ledgerRows(company);
        Outcome first = moneyService.pay(PERIOD.toString(), fx.key("twice"), body);
        Outcome second = moneyService.pay(PERIOD.toString(), fx.key("twice"), body);
        int twice = fx.ledgerRows(company) - before;
        assertThat(second.status()).isEqualTo(first.status()).isEqualTo(200);
        assertThat(second.body().ledgerIds()).isEqualTo(first.body().ledgerIds());
        assertThat(second.body().replayed()).isTrue();

        before = fx.ledgerRows(company);
        moneyService.pay(PERIOD.toString(), fx.key("other-1"), body);
        moneyService.pay(PERIOD.toString(), fx.key("other-2"), body);
        int otherKeys = fx.ledgerRows(company) - before;

        before = fx.ledgerRows(company);
        int ok = 0, replayed = 0;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int r = 0; r < rounds; r++) {
                String key = fx.key("race-" + r);
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<Outcome>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    futures.add(pool.submit(() -> {
                        start.await();
                        return moneyService.pay(PERIOD.toString(), key, body);
                    }));
                }
                Set<List<Long>> ids = new HashSet<>();
                for (Future<Outcome> f : futures) {
                    Outcome o = f.get();
                    ids.add(o.body().ledgerIds());
                    ok++;
                    if (o.body().replayed()) replayed++;
                }
                assertThat(ids).hasSize(1);
            }
        } finally {
            pool.shutdownNow();
        }
        int raced = fx.ledgerRows(company) - before;
        assertThat(List.of(twice, otherKeys, raced)).containsExactly(1, 2, rounds);
        assertThat(fx.snapshot(company)).isEqualTo(fx.ledgerSum(company));
        write("4-idempotency.md", String.format("""
                # 4단계 멱등성 (자동 생성)

                | 보낸 방법 | 요청 수 | 200 응답 | replayed = true | 늘어난 원장 행 |
                |---|---:|---:|---:|---:|
                | 같은 키로 차례로 2번 | 2 | 2 | 1 | %d |
                | 매번 다른 키로 2번 (대조군) | 2 | 2 | 0 | %d |
                | 같은 키로 %d개 동시 × %d회 | %d | %d | %d | %d |
                """, twice, otherKeys, threads, rounds, threads * rounds, ok, replayed, raced));
    }

    // ── 5단계: 잡 재실행 ──────────────────────────────────────────────────────

    private record State(Map<Long, Long> idToAmount, long sum) {
    }

    @Test
    @DisplayName("잡 재실행: DELETE+INSERT vs UPSERT vs 정산 안 된 것만 추가 (인계서 1,000건 · 원장 3,000행)")
    void rerun() throws IOException {
        int manifests = 1000;
        long emitter = fx.company("EMITTER"), transporter = fx.company("TRANSPORTER"), processor = fx.company("PROCESSOR");
        List<Long> companies = List.of(emitter, transporter, processor);
        prices(100_000, LocalDate.of(2001, 1, 1));
        fx.copies(fx.processed(emitter, transporter, processor, 1234.5, LocalDateTime.of(2001, 3, 15, 12, 0)), manifests - 1);
        long start = System.nanoTime();
        assertThat(runService.run(PERIOD.toString()).ledgerCount()).isEqualTo(manifests * 3);
        long firstRun = ms(start);

        Map<String, Runnable> strategies = new LinkedHashMap<>();
        strategies.put("DELETE + INSERT", this::deleteInsert);
        strategies.put("UPSERT (금액 덮어쓰기)", () -> upsert("amount = VALUES(amount)"));
        strategies.put("UPSERT (있으면 그대로)", () -> upsert("ledger_id = settlement_ledger.ledger_id"));
        strategies.put("정산 안 된 것만 추가 (선택, 실제 잡)", () -> runService.run(PERIOD.toString()));

        StringBuilder out = new StringBuilder("# 5단계 잡 재실행 (자동 생성)\n\nrewriteBatchedStatements=" + rewriteBatched() + " · 인계서 " + manifests + "건 · 원장 " + manifests * 3 + "행 · 첫 실행 " + firstRun
                + " ms · 재실행은 워밍업 1 + 측정 3회의 중앙값\n\n| 방법 | 재실행 ms (최소~최대) | 유지된 원장 id | 건너뛴 자동 증가 번호 | 단가를 바꾼 뒤 재실행: 금액이 바뀐 행 | 스냅샷 = 원장 합 |\n|---|---|---:|---:|---:|---|\n");
        Map<String, List<Long>> times = new LinkedHashMap<>();
        for (int r = 0; r < 4; r++) { // 방법을 번갈아 돌려 시간대 차이를 고르게 한다
            for (Map.Entry<String, Runnable> s : strategies.entrySet()) {
                start = System.nanoTime();
                s.getValue().run();
                if (r > 0) times.computeIfAbsent(s.getKey(), k -> new ArrayList<>()).add(ms(start));
            }
        }
        for (Map.Entry<String, Runnable> s : strategies.entrySet()) {
            State before = state(companies);
            long nextBefore = probeNextId(emitter);
            s.getValue().run();
            long burned = probeNextId(emitter) - nextBefore - 1;
            State after = state(companies);
            assertThat(after.idToAmount()).hasSize(manifests * 3);
            assertThat(after.sum()).isEqualTo(before.sum());
            long kept = before.idToAmount().keySet().stream().filter(after.idToAmount()::containsKey).count();

            // 이미 정산한 달의 단가가 바뀌었다 (처리일 이전에 시작하는 새 단가가 늦게 등록됨)
            prices(200_000, LocalDate.of(2001, 3, 1));
            Map<String, Long> amounts = amounts();
            s.getValue().run();
            Map<String, Long> repriced = amounts();
            long changed = amounts.entrySet().stream().filter(e -> !e.getValue().equals(repriced.get(e.getKey()))).count();
            boolean consistent = companies.stream().allMatch(c -> fx.snapshot(c) == fx.ledgerSum(c));
            jdbc.update("DELETE FROM unit_price WHERE waste_type_id = ? AND valid_from = '2001-03-01'", fx.wasteTypeId);
            if (changed > 0) deleteInsert(); // 원래 금액으로 되돌린다

            List<Long> t = times.get(s.getKey()).stream().sorted().toList();
            out.append(String.format("| %s | %d (%d~%d) | %d / %d | %d | %d | %s |%n", s.getKey(), t.get(t.size() / 2), t.get(0), t.get(t.size() - 1),
                    kept, manifests * 3, burned, changed, consistent ? "예" : "아니오"));
            assertThat(consistent).isTrue();
        }
        write("5-rerun.md", out.toString());
    }

    /** 그 달에 잡이 쓴 행을 지우고 전부 다시 계산한다. */
    private void deleteInsert() {
        tx.executeWithoutResult(s -> {
            List<NewLedgerEntry> entries = settleAll();
            Set<Long> companies = entries.stream().map(NewLedgerEntry::companyId).collect(Collectors.toSet());
            balanceRepository.lock(companies);
            jobSums().forEach((company, sum) -> balanceRepository.add(company, -sum));
            jdbc.update("DELETE FROM settlement_ledger WHERE period = ? AND manifest_id IS NOT NULL", PERIOD.toString());
            ledgerWriter.append(entries);
        });
    }

    /** 전부 다시 계산해 INSERT 하고, 이미 있으면 onDuplicate 대로. 스냅샷에는 앞뒤 합의 차이를 더한다. */
    private void upsert(String onDuplicate) {
        tx.executeWithoutResult(s -> {
            List<NewLedgerEntry> entries = settleAll();
            balanceRepository.lock(entries.stream().map(NewLedgerEntry::companyId).collect(Collectors.toSet()));
            Map<Long, Long> before = jobSums();
            jdbc.batchUpdate("INSERT INTO settlement_ledger (company_id, type, amount, manifest_id, period, created_at) VALUES (?, ?, ?, ?, ?, NOW(6)) "
                    + "ON DUPLICATE KEY UPDATE " + onDuplicate, entries, entries.size(), (ps, e) -> {
                ps.setLong(1, e.companyId());
                ps.setString(2, e.type().name());
                ps.setLong(3, e.amount());
                ps.setLong(4, e.manifestId());
                ps.setString(5, e.period().toString());
            });
            jobSums().forEach((company, sum) -> balanceRepository.add(company, sum - before.getOrDefault(company, 0L)));
        });
    }

    private List<NewLedgerEntry> settleAll() {
        PriceBook prices = new PriceBook(unitPriceRepository.findByValidFromLessThanEqual(PERIOD.atEndOfMonth()));
        List<NewLedgerEntry> entries = new ArrayList<>();
        long lastId = 0;
        while (true) {
            List<ProcessedManifest> page = manifestPort.findProcessed(PERIOD.atDay(1).atStartOfDay(), PERIOD.plusMonths(1).atDay(1).atStartOfDay(), lastId, 500);
            if (page.isEmpty()) return entries;
            page.forEach(m -> entries.addAll(prices.settle(m, PERIOD).orElseThrow()));
            lastId = page.get(page.size() - 1).id();
        }
    }

    private Map<Long, Long> jobSums() {
        Map<Long, Long> sums = new TreeMap<>();
        jdbc.query("SELECT company_id, SUM(amount) FROM settlement_ledger WHERE period = ? AND manifest_id IS NOT NULL GROUP BY company_id",
                rs -> { sums.put(rs.getLong(1), rs.getLong(2)); }, PERIOD.toString());
        return sums;
    }

    private State state(List<Long> companies) {
        Map<Long, Long> rows = new TreeMap<>();
        jdbc.query("SELECT ledger_id, amount FROM settlement_ledger WHERE period = ?", rs -> { rows.put(rs.getLong(1), rs.getLong(2)); }, PERIOD.toString());
        return new State(rows, companies.stream().mapToLong(fx::ledgerSum).sum());
    }

    private Map<String, Long> amounts() {
        Map<String, Long> rows = new TreeMap<>();
        jdbc.query("SELECT manifest_id, company_id, amount FROM settlement_ledger WHERE period = ?",
                rs -> { rows.put(rs.getLong(1) + "/" + rs.getLong(2), rs.getLong(3)); }, PERIOD.toString());
        return rows;
    }

    /** 다음 ledger_id 를 알려고 한 행을 넣었다가 롤백한다 (자동 증가 값은 롤백해도 돌아가지 않는다). */
    private long probeNextId(long company) {
        return tx.execute(s -> {
            fx.ledger(company, "ADJUST", 1, "2001-12");
            long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            long max = jdbc.queryForObject("SELECT MAX(ledger_id) FROM settlement_ledger", Long.class);
            s.setRollbackOnly();
            return Math.max(id, max);
        });
    }

    /** 묶음 INSERT 를 한 문장으로 합쳐 보내는 접속 옵션 (앱 기본 설정에는 없다). */
    private boolean rewriteBatched() {
        return Boolean.TRUE.equals(jdbc.execute((java.sql.Connection c) -> c.getMetaData().getURL().contains("rewriteBatchedStatements=true")));
    }

    private void prices(long emitterPrice, LocalDate validFrom) {
        fx.price("EMITTER", emitterPrice, validFrom);
        fx.price("TRANSPORTER", emitterPrice / 4, validFrom);
        fx.price("PROCESSOR", emitterPrice / 2, validFrom);
    }

    // ── 재기 · 쓰기 ───────────────────────────────────────────────────────────

    /** 안마다 warmup 뒤 rounds 번, 한 바퀴 안에서 번갈아 잰다. 결과는 정렬된 ns. */
    private static Map<String, long[]> measure(Map<String, Runnable> tasks, int warmup, int rounds) {
        Map<String, long[]> result = new LinkedHashMap<>();
        tasks.keySet().forEach(k -> result.put(k, new long[rounds]));
        for (int r = -warmup; r < rounds; r++) {
            for (Map.Entry<String, Runnable> t : tasks.entrySet()) {
                long start = System.nanoTime();
                t.getValue().run();
                long elapsed = System.nanoTime() - start;
                if (r >= 0) result.get(t.getKey())[r] = elapsed;
            }
        }
        result.values().forEach(Arrays::sort);
        return result;
    }

    private static String table(Map<String, long[]> results) {
        StringBuilder sb = new StringBuilder("| 방법 | 측정 | 최소 ms | p50 ms | p95 ms |\n|---|---:|---:|---:|---:|\n");
        results.forEach((name, t) -> sb.append(String.format(Locale.ROOT, "| %s | %d | %.2f | %.2f | %.2f |\n", name, t.length, t[0] / 1e6, pct(t, 50), pct(t, 95))));
        return sb.toString();
    }

    private static double pct(long[] sorted, int p) {
        return sorted[(int) Math.ceil(p / 100.0 * sorted.length) - 1] / 1e6;
    }

    private static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static void write(String file, String text) throws IOException {
        System.out.println(text);
        Path path = Path.of("build", "settlement", file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }
}

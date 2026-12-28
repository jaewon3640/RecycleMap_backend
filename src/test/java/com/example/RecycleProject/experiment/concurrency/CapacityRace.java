package com.example.RecycleProject.experiment.concurrency;

import com.example.RecycleProject.experiment.concurrency.CapacityStrategies.Outcome;
import com.example.RecycleProject.experiment.concurrency.CapacityStrategies.Strategy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 간단한 부하 실행기 (JMeter 대신). 용량 capacityKg 짜리 차량 하나의 배차 행을 새로 만들고,
 * threads 개 스레드가 출발 신호(CountDownLatch)에 맞춰 동시에 kg 씩 차감을 요청한다.
 * 실제 커밋이 필요하므로 트랜잭션 롤백 테스트를 쓰지 않고, 만든 행은 {@link #cleanUp} 에서 지운다.
 */
public final class CapacityRace {

    /** 한 요청의 결과와 지연 시간 (커넥션 풀 대기 포함, 호출 시작 → 응답) */
    public record Sample(Outcome outcome, long latencyNanos, Throwable error) {
    }

    /** 한 라운드 결과. finalAssignedKg = 끝난 뒤 DB 값, successes = 성공 응답 수 */
    public record Round(String strategy, int requests, int successes, BigDecimal capacityKg, BigDecimal kg,
                        BigDecimal finalAssignedKg, long wallNanos, List<Sample> samples) {

        /** 성공 응답대로라면 실린 양 */
        public BigDecimal promisedKg() {
            return kg.multiply(BigDecimal.valueOf(successes));
        }

        /** 과적: 성공이라고 답한 양이 용량을 넘었다 */
        public boolean overloaded() {
            return promisedKg().compareTo(capacityKg) > 0;
        }

        /** 갱신 손실: DB 에 남은 양이 성공 응답 수와 맞지 않는다 */
        public boolean lostUpdate() {
            return finalAssignedKg.compareTo(promisedKg()) != 0;
        }

        public long errors() {
            return samples.stream().filter(s -> s.error() != null).count();
        }
    }

    private final JdbcTemplate jdbc;
    private final List<Long> vehicles = new ArrayList<>();
    private final List<Long> dispatches = new ArrayList<>();
    private static final AtomicLong SEQ = new AtomicLong();

    public CapacityRace(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 용량 capacityKg 인 새 차량 + 빈 PLANNED 배차(assigned 0) 를 만든다 → 배차 id */
    public long newSlot(BigDecimal capacityKg) {
        long transporter = jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = 'SYNTH-T-0001'", Long.class);
        long processor = jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = 'SYNTH-P-0001'", Long.class);
        String plate = "EXP-" + (System.currentTimeMillis() % 100_000_000L) + "-" + SEQ.incrementAndGet();
        long vehicleId = insert("INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng) VALUES (?, ?, ?, 37.50, 127.00)",
                transporter, plate, capacityKg);
        vehicles.add(vehicleId);
        long dispatchId = insert("INSERT INTO dispatch (vehicle_id, dispatch_date, processor_id, status, assigned_kg, total_meters, version, created_at, updated_at) "
                + "VALUES (?, '2027-05-01', ?, 'PLANNED', 0.0, 0, 0, NOW(6), NOW(6))", vehicleId, processor);
        dispatches.add(dispatchId);
        return dispatchId;
    }

    public Round run(Strategy strategy, BigDecimal capacityKg, int threads, BigDecimal kg) throws Exception {
        long slotId = newSlot(capacityKg);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Sample>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    long t0 = System.nanoTime();
                    try {
                        Outcome o = strategy.reserve(slotId, kg);
                        return new Sample(o, System.nanoTime() - t0, null);
                    } catch (RuntimeException e) {
                        return new Sample(null, System.nanoTime() - t0, e);
                    }
                }));
            }
            ready.await();
            long w0 = System.nanoTime();
            start.countDown();
            List<Sample> samples = new ArrayList<>();
            for (Future<Sample> f : futures) samples.add(f.get(120, TimeUnit.SECONDS));
            long wall = System.nanoTime() - w0;

            int successes = (int) samples.stream().filter(s -> s.outcome() != null && s.outcome().reserved()).count();
            BigDecimal finalKg = jdbc.queryForObject("SELECT assigned_kg FROM dispatch WHERE dispatch_id = ?", BigDecimal.class, slotId);
            return new Round(strategy.name(), threads, successes, capacityKg, kg, finalKg, wall, samples);
        } finally {
            pool.shutdownNow();
        }
    }

    public void cleanUp() {
        for (Long id : dispatches) jdbc.update("DELETE FROM dispatch WHERE dispatch_id = ?", id);
        for (Long id : vehicles) jdbc.update("DELETE FROM vehicle WHERE vehicle_id = ?", id);
        dispatches.clear();
        vehicles.clear();
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }
}

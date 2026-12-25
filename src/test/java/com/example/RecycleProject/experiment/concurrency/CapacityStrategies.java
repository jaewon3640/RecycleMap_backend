package com.example.RecycleProject.experiment.concurrency;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 같은 차량 잔여 용량을 차감하는 4가지 방법 (경합 실험 전용, src/test).
 * 요청 하나 = 트랜잭션 하나 = "kg 만큼 실을 수 있으면 싣는다".
 */
public final class CapacityStrategies {

    /** reserved = 실었나, retries = 낙관적 락 재시도 횟수, waitNanos = 행 잠금을 기다린 시간, gaveUp = 재시도 한도 초과 */
    public record Outcome(boolean reserved, int retries, long waitNanos, boolean gaveUp) {
        static Outcome of(boolean reserved) {
            return new Outcome(reserved, 0, 0, false);
        }
    }

    public interface Strategy {
        String name();

        Outcome reserve(long slotId, BigDecimal kg);
    }

    private CapacityStrategies() {
    }

    public static List<Strategy> all(TransactionTemplate tx, JdbcTemplate jdbc, CapacitySlotRepository repo) {
        return List.of(new NoLock(tx, jdbc), new Pessimistic(tx, repo), new OptimisticRetry(tx, repo), new AtomicUpdate(tx, repo));
    }

    public static List<Strategy> safe(TransactionTemplate tx, CapacitySlotRepository repo) {
        return List.of(new Pessimistic(tx, repo), new OptimisticRetry(tx, repo), new AtomicUpdate(tx, repo));
    }

    /** 대조군: 락 없이 읽고(SELECT) → 자바에서 검사 → 읽은 값 + kg 를 쓴다(UPDATE). 읽기와 쓰기 사이에 다른 요청이 끼어든다. */
    public record NoLock(TransactionTemplate tx, JdbcTemplate jdbc) implements Strategy {
        public String name() {
            return "락 없음";
        }

        public Outcome reserve(long slotId, BigDecimal kg) {
            return tx.execute(status -> {
                Map<String, Object> row = jdbc.queryForMap(
                        "SELECT d.assigned_kg, v.capacity_kg FROM dispatch d JOIN vehicle v ON v.vehicle_id = d.vehicle_id "
                                + "WHERE d.dispatch_id = ?", slotId);
                BigDecimal assigned = (BigDecimal) row.get("assigned_kg");
                BigDecimal capacity = (BigDecimal) row.get("capacity_kg");
                if (assigned.add(kg).compareTo(capacity) > 0) return Outcome.of(false);
                jdbc.update("UPDATE dispatch SET assigned_kg = ? WHERE dispatch_id = ?", assigned.add(kg), slotId);
                return Outcome.of(true);
            });
        }
    }

    /** 안 1: @Lock(PESSIMISTIC_WRITE) = SELECT … FOR UPDATE 로 행을 잠그고 읽은 뒤 검사 · 차감, 커밋 때 잠금이 풀린다. */
    public record Pessimistic(TransactionTemplate tx, CapacitySlotRepository repo) implements Strategy {
        public String name() {
            return "비관적 락";
        }

        public Outcome reserve(long slotId, BigDecimal kg) {
            return tx.execute(status -> {
                long t0 = System.nanoTime();
                CapacitySlot slot = repo.findForUpdate(slotId).orElseThrow();
                long waited = System.nanoTime() - t0;
                if (!slot.fits(kg)) return new Outcome(false, 0, waited, false);
                slot.reserve(kg); // 커밋 때 UPDATE (version 도 오른다)
                return new Outcome(true, 0, waited, false);
            });
        }
    }

    /**
     * 안 2: @Version + 재시도. 잠그지 않고 읽고, 커밋 때 "UPDATE … WHERE version = 읽은 값" 이 0행이면 실패 → 새 트랜잭션으로 다시.
     * 재시도 사이에 1~5ms 무작위로 쉰다(모두가 같은 순간에 다시 부딪히지 않게). 한도를 넘으면 포기(실패 응답).
     */
    public record OptimisticRetry(TransactionTemplate tx, CapacitySlotRepository repo) implements Strategy {
        public static final int MAX_RETRIES = 50;

        public String name() {
            return "@Version + 재시도";
        }

        public Outcome reserve(long slotId, BigDecimal kg) {
            for (int attempt = 0; ; attempt++) {
                try {
                    boolean reserved = Boolean.TRUE.equals(tx.execute(status -> {
                        CapacitySlot slot = repo.findById(slotId).orElseThrow();
                        if (!slot.fits(kg)) return false;
                        slot.reserve(kg);
                        return true;
                    }));
                    return new Outcome(reserved, attempt, 0, false);
                } catch (OptimisticLockingFailureException e) {
                    if (attempt >= MAX_RETRIES) return new Outcome(false, attempt, 0, true);
                    sleepMillis(ThreadLocalRandom.current().nextInt(1, 6));
                }
            }
        }
    }

    /** 안 3: 조건부 원자 UPDATE 한 문장. 영향 행 수 1 = 실음, 0 = 용량 부족. */
    public record AtomicUpdate(TransactionTemplate tx, CapacitySlotRepository repo) implements Strategy {
        public String name() {
            return "원자 UPDATE";
        }

        public Outcome reserve(long slotId, BigDecimal kg) {
            Integer rows = tx.execute(status -> repo.reserveIfFits(slotId, kg));
            return Outcome.of(rows != null && rows == 1);
        }
    }

    private static void sleepMillis(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}

package com.example.RecycleProject.dispatch.internal.algorithm;

/**
 * 배차 알고리즘 입구 (implementation-plan §5-2). Spring · JPA 와 무관한 순수 Java 라 단위 테스트 · 벤치마크에서 그대로 쓴다.
 * <ol>
 *   <li>Clarke-Wright Savings 로 초기해 (용량 제약) — {@link SavingsConstruction}</li>
 *   <li>2-opt(경로 안) + relocate(경로 사이) 지역 탐색 — {@link LocalSearch}</li>
 * </ol>
 * 처리시설 하차는 경로의 고정 끝 지점이라 항상 마지막이다.
 */
public final class VrpSolver {

    static final double EPS = 1e-9;

    private VrpSolver() {
    }

    /**
     * @param savingsOnly 지역 탐색 전(Savings 단독) 해
     * @param improved    지역 탐색 후 해 (거리 ≤ savingsOnly)
     */
    public record Result(VrpSolution savingsOnly, VrpSolution improved, long savingsNanos, long localSearchNanos) {

        public long totalNanos() {
            return savingsNanos + localSearchNanos;
        }
    }

    public static Result solve(VrpProblem problem) {
        long t0 = System.nanoTime();
        VrpSolution initial = SavingsConstruction.build(problem);
        long t1 = System.nanoTime();
        VrpSolution improved = LocalSearch.improve(problem, initial);
        long t2 = System.nanoTime();
        return new Result(initial, improved, t1 - t0, t2 - t1);
    }

    /** Savings 단독 (비교용). */
    public static VrpSolution savingsOnly(VrpProblem problem) {
        return SavingsConstruction.build(problem);
    }
}

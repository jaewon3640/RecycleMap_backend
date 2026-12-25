package com.example.RecycleProject.dispatch.internal.algorithm;

/**
 * 평면 유클리드 거리 (CVRPLIB EUC_2D). rounded = true 면 TSPLIB 규칙대로 가장 가까운 정수로 반올림한다
 * (X 세트의 최적해 값이 이 규칙으로 계산되어 있다).
 */
public final class EuclideanDistanceProvider implements DistanceProvider {

    private final boolean rounded;

    public EuclideanDistanceProvider(boolean rounded) {
        this.rounded = rounded;
    }

    @Override
    public double meters(Location from, Location to) {
        double d = Math.hypot(from.lat() - to.lat(), from.lng() - to.lng());
        return rounded ? Math.floor(d + 0.5) : d; // TSPLIB nint
    }
}

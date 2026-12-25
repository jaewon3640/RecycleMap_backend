package com.example.RecycleProject.dispatch.internal.algorithm;

/** 대권 거리(하버사인) × 도로계수. 도로계수 기본값 1.3 (docs/w4-api-contract.md §0). */
public final class HaversineDistanceProvider implements DistanceProvider {

    public static final double DEFAULT_ROAD_FACTOR = 1.3;
    private static final double EARTH_RADIUS_M = 6_371_000.0;

    private final double roadFactor;

    public HaversineDistanceProvider() {
        this(DEFAULT_ROAD_FACTOR);
    }

    public HaversineDistanceProvider(double roadFactor) {
        if (roadFactor <= 0) throw new IllegalArgumentException("roadFactor must be positive");
        this.roadFactor = roadFactor;
    }

    @Override
    public double meters(Location from, Location to) {
        double lat1 = Math.toRadians(from.lat());
        double lat2 = Math.toRadians(to.lat());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(to.lng() - from.lng());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(h))) * roadFactor;
    }
}

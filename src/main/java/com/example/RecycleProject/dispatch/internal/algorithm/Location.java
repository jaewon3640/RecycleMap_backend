package com.example.RecycleProject.dispatch.internal.algorithm;

/**
 * 지점 좌표. 실제 배차에서는 위도 · 경도(도)다.
 * 벤치마크(CVRPLIB)의 평면 좌표는 lat = x, lng = y 로 넣고 {@link EuclideanDistanceProvider} 로 잰다.
 */
public record Location(double lat, double lng) {
}

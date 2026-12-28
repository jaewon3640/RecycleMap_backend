package com.example.RecycleProject.dispatch.internal.algorithm;

/**
 * 두 지점 사이 거리(m). 알고리즘은 이 인터페이스만 본다 (docs/w4-api-contract.md §0).
 * 지금은 하버사인 × 도로계수 근사, D2(OSRM 거리 행렬)가 생기면 행렬 조회 구현으로 바꾼다.
 * 2-opt 가 구간을 뒤집으므로 대칭(d(a,b) = d(b,a))이어야 한다.
 */
public interface DistanceProvider {

    double meters(Location from, Location to);
}

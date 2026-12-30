package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.tracking.internal.domain.LocationPoint;

import java.util.List;

/** 검증을 마친 점을 저장 쪽으로 넘긴다. 하나라도 넘기지 못하면 503 TRACKING_UNAVAILABLE 을 던진다 (단말이 묶음째 다시 보낸다). */
public interface LocationPublisher {

    void publish(List<LocationPoint> points);
}

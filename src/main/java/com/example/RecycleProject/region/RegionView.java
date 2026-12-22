package com.example.RecycleProject.region;

/** 다른 모듈에 넘기는 지역 정보. 엔티티(Region) 대신 필요한 값만 담는다. */
public record RegionView(Long id, String city) {
}

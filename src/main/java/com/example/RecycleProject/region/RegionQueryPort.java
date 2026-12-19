package com.example.RecycleProject.region;

import java.util.Optional;

/** 지역 조회 포트. 없을 때의 예외(메시지)는 호출하는 쪽이 정한다. */
public interface RegionQueryPort {

    Optional<RegionView> findRegion(Long regionId);
}

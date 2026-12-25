package com.example.RecycleProject.catalog;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** 폐기물 종류 조회 포트. manifest 가 인계서의 폐기물 종류를 확인·표시할 때 쓴다. */
public interface WasteTypeQueryPort {

    Optional<WasteTypeView> findWasteType(Long wasteTypeId);

    /** id → 폐기물 종류. 없는 id 는 결과에 없다. */
    Map<Long, WasteTypeView> findWasteTypes(Collection<Long> wasteTypeIds);
}

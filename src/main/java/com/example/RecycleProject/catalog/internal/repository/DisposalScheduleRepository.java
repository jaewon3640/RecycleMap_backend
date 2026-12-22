package com.example.RecycleProject.catalog.internal.repository;

import com.example.RecycleProject.catalog.internal.domain.Category;
import com.example.RecycleProject.catalog.internal.domain.DisposalSchedule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DisposalScheduleRepository extends JpaRepository<DisposalSchedule, Long> {
    // 특정 지역의 모든 배출일정을 조회
    List<DisposalSchedule> findByRegionId(Long regionId);

    // 특정 지역 + 특정 카테고리의 일정만 조회
    Optional<DisposalSchedule> findByRegionIdAndCategory(Long regionId, Category category);

    //2가지 지역과 카테고리 롹인시 중복이 없는지! 중복이 있으면 제회해야만 된다. 유일성 조건
    boolean existsByRegionIdAndCategory(Long regionId, Category category);

}

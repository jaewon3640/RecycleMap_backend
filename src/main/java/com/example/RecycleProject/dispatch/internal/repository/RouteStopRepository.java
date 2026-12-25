package com.example.RecycleProject.dispatch.internal.repository;

import com.example.RecycleProject.dispatch.internal.domain.RouteStop;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface RouteStopRepository extends JpaRepository<RouteStop, Long> {

    /** 주어진 인계서 중 이미 어느 배차(상태 무관)에 들어가 있는 것. */
    @Query("select s.manifestId from RouteStop s where s.manifestId in :manifestIds")
    List<Long> findDispatchedAmong(@Param("manifestIds") Collection<Long> manifestIds);

    boolean existsByManifestId(Long manifestId);
}

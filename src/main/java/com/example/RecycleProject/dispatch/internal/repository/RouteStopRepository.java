package com.example.RecycleProject.dispatch.internal.repository;

import com.example.RecycleProject.dispatch.DispatchStatus;
import com.example.RecycleProject.dispatch.internal.domain.RouteStop;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RouteStopRepository extends JpaRepository<RouteStop, Long> {

    /** 주어진 인계서 중 이미 어느 배차(상태 무관)에 들어가 있는 것. */
    @Query("select s.manifestId from RouteStop s where s.manifestId in :manifestIds")
    List<Long> findDispatchedAmong(@Param("manifestIds") Collection<Long> manifestIds);

    boolean existsByManifestId(Long manifestId);

    /** 이 인계서가 주어진 상태의 배차에 들어 있나 (PLANNED 배차 인계서의 W3 직접 배정 막기, 계약 §4d). */
    boolean existsByManifestIdAndDispatch_Status(Long manifestId, DispatchStatus status);

    Optional<RouteStop> findByManifestId(Long manifestId);
}

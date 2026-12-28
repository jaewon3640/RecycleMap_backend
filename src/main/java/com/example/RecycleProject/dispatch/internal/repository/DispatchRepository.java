package com.example.RecycleProject.dispatch.internal.repository;

import com.example.RecycleProject.dispatch.internal.domain.Dispatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/** 목록 조회는 차량을 JOIN FETCH 한다 (정지점은 @BatchSize 로 묶어 읽는다). */
public interface DispatchRepository extends JpaRepository<Dispatch, Long> {

    @Query("select d from Dispatch d join fetch d.vehicle v where d.date = :date order by v.id")
    List<Dispatch> findByDate(@Param("date") LocalDate date);

    @Query("select d from Dispatch d join fetch d.vehicle v where d.date = :date and v.transporterId = :transporterId order by v.id")
    List<Dispatch> findByDateAndTransporter(@Param("date") LocalDate date, @Param("transporterId") Long transporterId);

    @Query("select d from Dispatch d join fetch d.vehicle v where d.date = :date and v.id in :vehicleIds order by v.id")
    List<Dispatch> findByDateAndVehicles(@Param("date") LocalDate date, @Param("vehicleIds") Collection<Long> vehicleIds);

    boolean existsByVehicleIdAndDate(Long vehicleId, LocalDate date);
}

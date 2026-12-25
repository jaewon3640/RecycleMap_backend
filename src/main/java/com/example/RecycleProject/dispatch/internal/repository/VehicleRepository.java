package com.example.RecycleProject.dispatch.internal.repository;

import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VehicleRepository extends JpaRepository<Vehicle, Long> {

    List<Vehicle> findAllByOrderByIdAsc();

    List<Vehicle> findByTransporterIdOrderByIdAsc(Long transporterId);
}

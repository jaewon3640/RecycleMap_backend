package com.example.RecycleProject.dispatch.internal.repository;

import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface VehicleRepository extends JpaRepository<Vehicle, Long> {

    List<Vehicle> findAllByOrderByIdAsc();

    Optional<Vehicle> findByPlate(String plate);

    List<Vehicle> findByTransporterIdOrderByIdAsc(Long transporterId);
}

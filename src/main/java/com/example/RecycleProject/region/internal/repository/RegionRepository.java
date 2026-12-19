package com.example.RecycleProject.region.internal.repository;

import com.example.RecycleProject.region.Region;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RegionRepository extends JpaRepository<Region, Long> {
    Optional<Region> findByCityAndDistrictAndDong(String city, String district, String dong);
}

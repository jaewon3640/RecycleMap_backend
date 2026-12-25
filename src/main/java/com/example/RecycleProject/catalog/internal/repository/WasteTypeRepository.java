package com.example.RecycleProject.catalog.internal.repository;

import com.example.RecycleProject.catalog.internal.domain.WasteType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WasteTypeRepository extends JpaRepository<WasteType, Long> {

    List<WasteType> findAllByOrderByCodeAsc();
}

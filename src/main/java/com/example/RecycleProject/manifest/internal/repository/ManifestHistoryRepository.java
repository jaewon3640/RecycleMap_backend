package com.example.RecycleProject.manifest.internal.repository;

import com.example.RecycleProject.manifest.internal.domain.ManifestHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ManifestHistoryRepository extends JpaRepository<ManifestHistory, Long> {

    List<ManifestHistory> findByManifestIdOrderByIdAsc(Long manifestId);

    long countByManifestId(Long manifestId);
}

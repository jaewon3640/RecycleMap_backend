package com.example.RecycleProject.manifest.internal.repository;

import com.example.RecycleProject.manifest.internal.domain.Weighing;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WeighingRepository extends JpaRepository<Weighing, Long> {

    Optional<Weighing> findByManifestId(Long manifestId);

    boolean existsByManifestId(Long manifestId);

    List<Weighing> findByManifestIdIn(Collection<Long> manifestIds);
}

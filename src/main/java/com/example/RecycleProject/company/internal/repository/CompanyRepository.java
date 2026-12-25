package com.example.RecycleProject.company.internal.repository;

import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.internal.domain.Company;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CompanyRepository extends JpaRepository<Company, Long> {

    List<Company> findByRoleOrderByNameAsc(CompanyRole role);

    List<Company> findAllByOrderByNameAsc();
}

package com.example.RecycleProject.company.internal.service;

import com.example.RecycleProject.company.CompanyLocation;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.company.PickupDefaults;
import com.example.RecycleProject.company.internal.domain.Company;
import com.example.RecycleProject.company.internal.repository.CompanyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class CompanyService implements CompanyQueryPort {

    private final CompanyRepository companyRepository;

    /** role 이 없으면 전체, 이름순. */
    public List<CompanyView> findAll(CompanyRole role) {
        List<Company> companies = (role == null)
                ? companyRepository.findAllByOrderByNameAsc()
                : companyRepository.findByRoleOrderByNameAsc(role);
        return companies.stream().map(Company::toView).toList();
    }

    @Override
    public Optional<CompanyView> findCompany(Long companyId) {
        if (companyId == null) return Optional.empty();
        return companyRepository.findById(companyId).map(Company::toView);
    }

    @Override
    public Map<Long, CompanyView> findCompanies(Collection<Long> companyIds) {
        if (companyIds.isEmpty()) return Map.of();
        return companyRepository.findAllById(companyIds).stream()
                .map(Company::toView)
                .collect(Collectors.toMap(CompanyView::id, Function.identity()));
    }

    @Override
    public Map<Long, CompanyLocation> findLocations(Collection<Long> companyIds) {
        if (companyIds.isEmpty()) return Map.of();
        return companyRepository.findAllById(companyIds).stream()
                .map(Company::toLocation)
                .collect(Collectors.toMap(CompanyLocation::id, Function.identity()));
    }

    @Override
    public Map<Long, PickupDefaults> findPickupDefaults(Collection<Long> companyIds) {
        if (companyIds.isEmpty()) return Map.of();
        return companyRepository.findAllById(companyIds).stream()
                .map(Company::toPickupDefaults)
                .collect(Collectors.toMap(PickupDefaults::companyId, Function.identity()));
    }
}

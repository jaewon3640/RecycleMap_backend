package com.example.RecycleProject.company;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** 사업장 조회 포트. auth(로그인 응답), manifest(당사자 이름·역할 확인), dispatch(위치)가 쓴다. */
public interface CompanyQueryPort {

    Optional<CompanyView> findCompany(Long companyId);

    /** id → 사업장. 없는 id 는 결과에 없다. */
    Map<Long, CompanyView> findCompanies(Collection<Long> companyIds);

    /** id → 사업장 위치. 없는 id 는 결과에 없다. */
    Map<Long, CompanyLocation> findLocations(Collection<Long> companyIds);
}

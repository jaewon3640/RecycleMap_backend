package com.example.RecycleProject.company;

/** 다른 모듈에 넘기는 사업장 정보. 엔티티는 company.internal 밖으로 나가지 않는다. */
public record CompanyView(Long id, String name, CompanyRole role, String district) {
}

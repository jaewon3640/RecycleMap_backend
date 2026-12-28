package com.example.RecycleProject.company;

/**
 * 사업장 위치 (배차 모듈용: 수거 지점 = 배출 회사, 하차 = 처리 회사, docs/w4-api-contract.md §5).
 * CompanyView 에 좌표를 넣지 않은 까닭: GET /api/companies 응답 형식(w3 §4)을 바꾸지 않기 위해서다.
 * 좌표가 아직 없는 사업장은 lat · lng 가 null 이다.
 */
public record CompanyLocation(Long id, String name, CompanyRole role, Double lat, Double lng) {

    public boolean hasCoordinates() {
        return lat != null && lng != null;
    }
}

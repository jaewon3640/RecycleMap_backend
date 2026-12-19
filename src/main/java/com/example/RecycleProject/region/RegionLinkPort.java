package com.example.RecycleProject.region;

/**
 * 사용자에게 지역을 연결할 때 쓰는 포트.
 * User.region 이 JPA 연관관계(FK)라서 값이 아니라 Region 엔티티를 돌려준다.
 */
public interface RegionLinkPort {

    /** PK 로 조회한다. 없으면 RegionNotFoundException. */
    Region getById(Long regionId);

    /** (city, district, dong) 으로 찾고, 없으면 만든다. */
    Region getOrCreateRegion(RegionDTO dto);
}

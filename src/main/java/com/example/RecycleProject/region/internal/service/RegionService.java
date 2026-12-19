package com.example.RecycleProject.region.internal.service;

import com.example.RecycleProject.region.RegionDTO;
import com.example.RecycleProject.region.internal.repository.RegionRepository;
import com.example.RecycleProject.region.Region;
import com.example.RecycleProject.region.RegionLinkPort;
import com.example.RecycleProject.region.RegionNotFoundException;
import com.example.RecycleProject.region.RegionQueryPort;
import com.example.RecycleProject.region.RegionView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RegionService implements RegionQueryPort, RegionLinkPort {

    private final RegionRepository regionRepository;

    /*
      있으면 만들고 없으면 없으면 생성, RegionService는 지역 객체응 생성하거나
      찾아오는 역할만 하고 실제로 지역으로 지정하는것은 UserServuce에서 지정하여야 된다.
     */
    @Override
    @Transactional
    public Region getOrCreateRegion(RegionDTO dto){
        return regionRepository.findByCityAndDistrictAndDong(dto.getCity(), dto.getDistrict(), dto.getDong())
                .orElseGet(() -> regionRepository.save(dto.toEntity()));
    }

    // 지역 전체 목록 (프론트가 하드코딩 대신 이걸로 로드 → region_id 단일 진실)
    public List<Region> findAll() {
        return regionRepository.findAll();
    }

    // PK 로 단건 조회 (지역 직접 선택 시 사용)
    @Override
    public Region getById(Long regionId) {
        return regionRepository.findById(regionId)
                .orElseThrow(() -> new RegionNotFoundException("해당 지역이 없습니다. id=" + regionId));
    }

    @Override
    public Optional<RegionView> findRegion(Long regionId) {
        return regionRepository.findById(regionId)
                .map(region -> new RegionView(region.getId(), region.getCity()));
    }
}

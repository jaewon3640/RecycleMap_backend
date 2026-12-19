package com.example.RecycleProject.region.internal.controller;

import com.example.RecycleProject.region.RegionDTO;
import com.example.RecycleProject.region.internal.service.RegionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class RegionController {

    private final RegionService regionService;

    // 지역 전체 목록 조회 (프론트가 하드코딩 대신 이걸로 로드)
    @GetMapping("/api/regions")
    public ResponseEntity<List<RegionDTO.Response>> getRegions() {
        List<RegionDTO.Response> regions = regionService.findAll().stream()
                .map(RegionDTO.Response::from)
                .toList();
        return ResponseEntity.ok(regions);
    }

}

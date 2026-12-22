package com.example.RecycleProject.catalog.internal.controller;

import com.example.RecycleProject.catalog.internal.dto.TrashDetailDTO;
import com.example.RecycleProject.catalog.internal.domain.Category;
import com.example.RecycleProject.catalog.internal.service.TrashDetailService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/*
    1. 특정 지역 과 카테고리로 배출요령을 조회
    2. 품목 이름을 통해서 조회, 이때 지역의 대한 배출요령을 출시해야 된다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/trash-detail")
@Slf4j
public class TrashDetailController {

    private final TrashDetailService trashDetailService;

    @GetMapping("/one-trash")
    public ResponseEntity<TrashDetailDTO.Response> getOneTrashDetail
            (@ModelAttribute @Valid TrashDetailDTO.Request dto) {

        log.info("배출정보 단건 조회  RegionId : {}, Category : {}", dto.getRegionId(), dto.getCategory());
        TrashDetailDTO.Response result = trashDetailService.getDetailByRegionAndCategory(dto);

        log.debug("조회된 베출 정보 Result : {}", result);

        return ResponseEntity.ok(result);
    }

    @GetMapping("/name")
    public ResponseEntity<Page<TrashDetailDTO.Response>> getByItemName(
            @RequestParam String itemName,
            @RequestParam Long regionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return ResponseEntity.ok(trashDetailService.searchByItemName(itemName, regionId, PageRequest.of(page, size)));
    }

    /*
        카테고리를 통해서 모든 배출 요령을 조회
     */
    @GetMapping("/all-trash")
    public ResponseEntity<List<TrashDetailDTO.Response>> getAllByCategory(
            @RequestParam Long regionId,
            @RequestParam Category category) {
        // 서비스는 캐시 안정성을 위해 CacheList 로 감싸 반환 → 여기서 items 만 꺼내 응답(API 형태 불변)
        List<TrashDetailDTO.Response> result =
                trashDetailService.getAllDetailByCategory(category, regionId).getItems();

        return ResponseEntity.ok(result);
    }
}

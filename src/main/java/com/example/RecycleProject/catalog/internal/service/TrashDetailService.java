package com.example.RecycleProject.catalog.internal.service;

import com.example.RecycleProject.common.dto.CacheList;
import com.example.RecycleProject.catalog.internal.dto.TrashDetailDTO;
import com.example.RecycleProject.catalog.internal.domain.Category;
import com.example.RecycleProject.common.config.RedisConfig;
import com.example.RecycleProject.catalog.internal.repository.TrashDetailRepository;
import com.example.RecycleProject.catalog.internal.domain.TrashDetail;
import com.example.RecycleProject.region.RegionNotFoundException;
import com.example.RecycleProject.region.RegionQueryPort;
import com.example.RecycleProject.region.RegionView;
import com.example.RecycleProject.catalog.TrashDetailNotFoundException;
import com.example.RecycleProject.catalog.TrashDetailQueryPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;

/*
    1. 특정 지역 과 카테고리로 배출요령을 조회
    2. 품목 이름을 통해서 조회
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TrashDetailService implements TrashDetailQueryPort {

    private final TrashDetailRepository trashDetailRepository;
    private final RegionQueryPort regionQueryPort;

    /*
        1. 특정 지역과 카테고리로 배출요령 엔티티를 조회한다.
        dto 반환은 컨트롤러에서 하는것이 아닌 서비스에서 반환하자
        dto에서 JSON 방식을 이용하는데 get하게 된다면? 이는 String 타입이므로!
        물론 Enum으로 받아도 되는데 바로 400 에러가 뜨니 커스텀 예외처리 하ㅣㄱ 위해 변환하자

     */
    @Cacheable(value = RedisConfig.CACHE_TRASH_ONE, key = "#dto.regionId + ':' + #dto.category")
    public TrashDetailDTO.Response getDetailByRegionAndCategory(TrashDetailDTO.Request dto) {
        log.info("[TrashDetail 조회] RegionId : {} , Category : {}", dto.getRegionId(), dto.getCategory());

        RegionView region = regionQueryPort.findRegion(dto.getRegionId())
                .orElseThrow(() -> {
                    log.warn("[RegionNotFound] 존재하지 않는 지역 ID 조회 시도: {}", dto.getRegionId());
                    return new RegionNotFoundException("존재하지 않는 지역입니다.");
                });

        Category category = dto.getCategory();

        Optional<TrashDetail> byRegionAndCategory
                = trashDetailRepository.findByRegionIdAndCategory(region.id(), category);

        if (byRegionAndCategory.isPresent()) {
            TrashDetail trashDetail = byRegionAndCategory.get();
            return new TrashDetailDTO.Response(trashDetail, region.city());
        }else{
            throw new TrashDetailNotFoundException("해당 카테고리의 배출 정보를 찾을수 없습니다.");
        }
    }

    // 품목 이름 검색 (검색어가 다양해 캐싱 미적용, 페이징 적용)
    public Page<TrashDetailDTO.Response> searchByItemName(String itemName, Long regionId, Pageable pageable) {
        RegionView region = regionQueryPort.findRegion(regionId)
                .orElseThrow(() -> new RegionNotFoundException("존재하지 않는 지역입니다."));

        return trashDetailRepository.findByItemNameContainingAndRegionId(itemName, region.id(), pageable)
                .map(trashDetail -> new TrashDetailDTO.Response(trashDetail, region.city()));
    }

    //3. 카테고리를 이용한 전체 조회
    //   반환을 CacheList 로 감싼다: GenericJackson2JsonRedisSerializer 가 root-level List 를
    //   round-trip 하지 못해(캐시 hit 시 500) 객체 필드로 한 번 감싸 직렬화 안정성을 확보한다.
    @Cacheable(value = RedisConfig.CACHE_TRASH_ALL, key = "'all:' + #regionId + ':' + #category")
    public CacheList<TrashDetailDTO.Response> getAllDetailByCategory(Category category, Long regionId) {
        // String을 Enum으로 변환
        RegionView region = regionQueryPort.findRegion(regionId)
                .orElseThrow(() -> new RegionNotFoundException("해당 지역을 찾을수 없습니다."));

        List<TrashDetailDTO.Response> list = trashDetailRepository.findAllByCategoryAndRegionId(category, region.id())
                .stream()
                .map(trashDetail -> new TrashDetailDTO.Response(trashDetail, region.city()))
                .toList();

        return new CacheList<>(list);
    }

    @Override
    public boolean existsTrashDetail(Long trashDetailId) {
        return trashDetailRepository.findById(trashDetailId).isPresent();
    }
}

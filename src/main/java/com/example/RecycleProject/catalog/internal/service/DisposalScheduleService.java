package com.example.RecycleProject.catalog.internal.service;

import com.example.RecycleProject.common.dto.CacheList;
import com.example.RecycleProject.catalog.internal.dto.DisposalScheduleRequest;
import com.example.RecycleProject.catalog.internal.dto.DisposalScheduleResponse;
import com.example.RecycleProject.catalog.internal.domain.Category;
import com.example.RecycleProject.catalog.internal.repository.DisposalScheduleRepository;
import com.example.RecycleProject.common.config.RedisConfig;
import com.example.RecycleProject.catalog.internal.domain.DisposalSchedule;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.region.RegionNotFoundException;
import com.example.RecycleProject.region.RegionQueryPort;
import com.example.RecycleProject.region.RegionView;
import com.example.RecycleProject.catalog.internal.exception.ScheduleException;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)


public class DisposalScheduleService {
    private final DisposalScheduleRepository disposalScheduleRepository;

    private final RegionQueryPort regionQueryPort;

    //특정 지역과 카테고리에 해당하는 배출 일정 조회
    /*
        조회 에서는 엔티티 변환이 딱히 필요 없음 트랜젝션이 일어나지 않기 때문에
     */
    public DisposalScheduleResponse getDisposalSchedule(DisposalScheduleRequest disposalDTO) {
        log.info("[일정 단건 조회 시작] RegionId: {}, Category: {}", disposalDTO.getRegionId(), disposalDTO.getCategory());

        RegionView region = regionQueryPort.findRegion(disposalDTO.getRegionId())
                .orElseThrow(() -> new RegionNotFoundException("존재하지 않는 지역입니다."));


        try {
            Category category = disposalDTO.getCategory();
            Optional<DisposalSchedule> entityList = disposalScheduleRepository.findByRegionIdAndCategory(region.id(), category);

            if (entityList.isPresent()) {
                log.info("[일정 단건 조회 성공] Schedule ID: {}", entityList.get().getId());
                return new DisposalScheduleResponse(entityList.get(), region.city());
            } else {
                log.warn("[ScheduleNotFound] 일정 정보 없음 - Region: {}, Category: {}", region.city(), category);
                throw new ScheduleException(ErrorCode.SCHEDULE_NOT_FOUND, "존재하지 않는 일정 입니다");
            }
        }
        catch (IllegalArgumentException e) {
            log.error("[InvalidCategory] 잘못된 카테고리 값: {}", disposalDTO.getCategory());
            throw e;
        }


    }


    // 특정 지역의 모든 배출일정을 조회
    /*
        이떄 지역으만 조회를 할수 있으니 파라미터는 DTO가 아닌 단순하게 하는것을 권장한다.
        DTO로 해도는 되는데 카테고리등의 모든 값을 채워서 보내니 컨트롤러가 복잡해짐
     */
    //   반환을 CacheList 로 감싼다: GenericJackson2JsonRedisSerializer 가 root-level List 를
    //   round-trip 하지 못해(캐시 hit 시 500) 객체 필드로 한 번 감싸 직렬화 안정성을 확보한다.
    @Cacheable(value = RedisConfig.CACHE_SCHEDULE, key = "#regionId")
    public CacheList<DisposalScheduleResponse> getAllDisposalSchedule(Long regionId) {
        RegionView region = regionQueryPort.findRegion(regionId)
                .orElseThrow(() -> new RegionNotFoundException("존재하지 않는 지역입니다."));


        List<DisposalSchedule> byRegion = disposalScheduleRepository.findByRegionId(region.id());

        List<DisposalScheduleResponse> dtoList = new ArrayList<>();

        for (DisposalSchedule schedule : byRegion) {
            DisposalScheduleResponse disposalScheduleResponse = new DisposalScheduleResponse(schedule, region.city());
            dtoList.add(disposalScheduleResponse);
        }

        return new CacheList<>(dtoList);
    }

    /*
        배출 일정 등록
        1. 해당 지역이 실제로 존재하는지 확인하면서 객체를 가져오기
        2, DTO를 바탕으로 엔티티 생성
        3. DB에 저장후에 id를 반환한다.
        id반환 이유는? 상세페이지로 이동을 시키거나, 등록되었다는 문자를 날리기 위함
     */
    @CacheEvict(value = RedisConfig.CACHE_SCHEDULE, key = "#dto.regionId")
    @Transactional
    public Long saveSchedule(DisposalScheduleRequest dto) {
        RegionView region = regionQueryPort.findRegion(dto.getRegionId())
                .orElseThrow(() -> new RegionNotFoundException("존재하지 않는 지역입니다."));

        Category category = dto.getCategory();

        if (disposalScheduleRepository.existsByRegionIdAndCategory(region.id(), category)) {
            throw new ScheduleException(ErrorCode.DUPLICATE_SCHEDULE);
        }

        DisposalSchedule schedule = dto.toEntity();

        return disposalScheduleRepository.save(schedule).getId();
    }

}

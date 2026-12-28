package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import com.example.RecycleProject.dispatch.internal.dto.DispatchDTO;
import com.example.RecycleProject.dispatch.internal.repository.VehicleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** GET /api/vehicles?transporterId= : 관리자는 전체(또는 그 회사), 운반자는 자기 회사 차량만 (계약 §2 조회 권한). */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class VehicleService {

    private final VehicleRepository vehicleRepository;
    private final DispatchViewAssembler assembler;

    public List<DispatchDTO.VehicleView> list(Long transporterId, AuthenticatedActor actor) {
        DispatchService.checkVehicleActor(actor, null); // 관리자 또는 운반자
        Long company = transporterId;
        if (!actor.isAdmin()) {
            if (transporterId != null && !transporterId.equals(actor.companyId())) {
                throw new ApiException(ErrorCode.ACCESS_DENIED, "다른 운반 회사의 차량은 볼 수 없습니다.");
            }
            company = actor.companyId();
        }
        List<Vehicle> vehicles = (company == null)
                ? vehicleRepository.findAllByOrderByIdAsc()
                : vehicleRepository.findByTransporterIdOrderByIdAsc(company);
        return assembler.vehicles(vehicles);
    }
}

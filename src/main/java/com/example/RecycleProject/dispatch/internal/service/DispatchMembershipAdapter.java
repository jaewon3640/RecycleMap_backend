package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.dispatch.DispatchStatus;
import com.example.RecycleProject.dispatch.internal.repository.RouteStopRepository;
import com.example.RecycleProject.manifest.DispatchMembershipPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** manifest 가 정의한 {@link DispatchMembershipPort} 의 구현 (dispatch → manifest 방향이라 순환 없음). */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class DispatchMembershipAdapter implements DispatchMembershipPort {

    private final RouteStopRepository routeStopRepository;

    @Override
    public boolean isInPlannedDispatch(Long manifestId) {
        return routeStopRepository.existsByManifestIdAndDispatch_Status(manifestId, DispatchStatus.PLANNED);
    }
}

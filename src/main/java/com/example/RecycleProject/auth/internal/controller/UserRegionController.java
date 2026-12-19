package com.example.RecycleProject.auth.internal.controller;

import com.example.RecycleProject.auth.internal.service.UserService;
import com.example.RecycleProject.region.RegionDTO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 사용자의 지역을 바꾸는 요청. User 를 고치는 일이라 region 이 아니라 auth 모듈에 둔다. */
@RestController
@RequiredArgsConstructor
public class UserRegionController {

    private final UserService userService;

    // 지역을 등록 시켜주는 메서드
    @PostMapping("/api/user/region")
    public ResponseEntity<String> updateRegion(
            @AuthenticationPrincipal Long userId,
            @RequestBody @Valid RegionDTO regionDTO)
    {

        userService.updateMyRegion(userId, regionDTO);
        return ResponseEntity.ok("지역 저장 성공");
    }
}

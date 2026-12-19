package com.example.RecycleProject.auth.internal.controller;

import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.dto.JoinRequest;
import com.example.RecycleProject.auth.internal.dto.JwtDTO.TokenResponse;
import com.example.RecycleProject.auth.internal.dto.LoginRequest;
import com.example.RecycleProject.auth.internal.dto.RefreshRequest;
import com.example.RecycleProject.auth.internal.service.AuthService;
import com.example.RecycleProject.auth.internal.service.UserService;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** HTTP 요청/응답만 다룬다. 로그인·재발급 흐름은 AuthService 에 있다. */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/auth")
public class LoginController {
    private final AuthService authService;
    private final UserService userService;

    @PostMapping("/signup")
    public ResponseEntity<String> signup(@RequestBody @Valid JoinRequest request) {
        authService.signup(request);
        return ResponseEntity.ok("회원가입 성공");
    }

    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@RequestBody @Valid LoginRequest request){
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/logout")
    public ResponseEntity<String> logout(@AuthenticationPrincipal Long userId,
                                         jakarta.servlet.http.HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        String accessToken = (bearerToken != null && bearerToken.startsWith("Bearer "))
                ? bearerToken.substring(7)
                : null;

        authService.logout(userId, accessToken);
        return ResponseEntity.ok("로그아웃 성공");
    }

    @PostMapping("/refresh")
    public ResponseEntity<TokenResponse> refresh(@RequestBody @Valid RefreshRequest request) {
        return ResponseEntity.ok(authService.refresh(request.getRefreshToken()));
    }

    @GetMapping("/me")
    public ResponseEntity<TokenResponse.UserResponse> me(@AuthenticationPrincipal Long userId) {
        // /api/auth/** 는 permitAll 이라 토큰이 없거나 만료·로그아웃된 요청도 여기까지 온다
        if (userId == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED);
        }
        User user = userService.findOne(userId);

        // UserResponse DTO로 변환하여 민감 정보(비밀번호 등) 제외
        TokenResponse.UserResponse response = TokenResponse.UserResponse.builder()
                .id(user.getId())
                .email(user.getEmail())
                .nickname(user.getName())
                .role(user.getRole().name())
                .build();

        return ResponseEntity.ok(response);
    }
}

package com.example.RecycleProject.auth.internal.controller;

import com.example.RecycleProject.auth.internal.dto.JoinRequest;
import com.example.RecycleProject.auth.internal.dto.JwtDTO;
import com.example.RecycleProject.auth.internal.dto.LoginRequest;
import com.example.RecycleProject.auth.internal.dto.RefreshRequest;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.jwt.RefreshLock;
import com.example.RecycleProject.auth.internal.constants.RedisKeys;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Optional;

import static com.example.RecycleProject.auth.internal.dto.JwtDTO.*;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/auth")
public class LoginController {
    private final UserService userService;
    private final JwtTokenProvider jwtTokenProvider;
    private final RedisTemplate<String, Object> redisTemplate;
    private final RefreshLock refreshLock;


    @PostMapping("/signup")
    public ResponseEntity<String> signup(@RequestBody @Valid JoinRequest request) {
        // 비밀번호 확인 로직

        if (!request.getPassword().equals(request.getPasswordCheck())) {
            throw new ApiException(ErrorCode.PASSWORD_MISMATCH); // 400 {code, message}
        }

        userService.join(request);
        return ResponseEntity.ok("회원가입 성공");
    }

    /*
        로그인 성공시에 토큰을 발급 받을수 있도록한다.
        1. 유저 검증
        2. 토큰생성
     */

    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@RequestBody @Valid LoginRequest request){

        User user = userService.login(request);

        String accessToken = jwtTokenProvider.createAccessToken(user.getId(),user.getRole());
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId(),user.getRole());

        redisTemplate.opsForValue().set(
                RedisKeys.refresh(user.getId()),
                refreshToken,
                Duration.ofDays(14)
        );

        TokenResponse response = TokenResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .nickname(user.getName())
                .role(user.getRole().name())
                .build();

        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<String> logout(@AuthenticationPrincipal Long userId,
                                         jakarta.servlet.http.HttpServletRequest request) {
        // 1. Access Token 추출 (null 방어)
        String bearerToken = request.getHeader("Authorization");
        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            String accessToken = bearerToken.substring(7);

            // 2. Access Token 남은 만료시간만큼 블랙리스트 등록
            //    만료된 토큰이면 ExpiredJwtException이 발생할 수 있으므로 try-catch 처리
            try {
                long remainingSeconds = jwtTokenProvider.getRemainingSeconds(accessToken);
                if (remainingSeconds > 0) {
                    redisTemplate.opsForValue().set(
                            RedisKeys.blacklist(accessToken),
                            "logout",
                            Duration.ofSeconds(remainingSeconds)
                    );
                }
            } catch (Exception e) {
                // 토큰이 이미 만료되었거나 유효하지 않으면 블랙리스트 등록 불필요
            }
        }

        // 3. Refresh Token 삭제 - userId가 null이면 토큰에서 직접 추출
        Long resolvedUserId = userId;
        if (resolvedUserId == null && bearerToken != null && bearerToken.startsWith("Bearer ")) {
            try {
                resolvedUserId = jwtTokenProvider.getUserId(bearerToken.substring(7));
            } catch (Exception e) {
                // 토큰에서 userId 추출 실패 시 무시
            }
        }
        if (resolvedUserId != null) {
            redisTemplate.delete(RedisKeys.refresh(resolvedUserId));
        }

        return ResponseEntity.ok("로그아웃 성공");
    }

    /*
        Access Token 만료 시 재로그인 없이 새 Access Token 을 발급한다.
        1. refresh 서명/만료 검증 (실패 → 401 재로그인 유도)
        2. SETNX 락으로 동일 유저 동시 refresh 중복 처리 차단
        3. 서버 보관본(refresh:{userId})과 대조 (로그아웃/탈취 교체 차단)
        4. 새 Access Token 발급 (refresh 는 회전하지 않고 기존 것 유지)
     */
    @PostMapping("/refresh")
    public ResponseEntity<TokenResponse> refresh(@RequestBody @Valid RefreshRequest request) {
        String refreshToken = request.getRefreshToken();

        // 1. 서명/만료 검증 — 만료되었거나 위조면 재발급 불가
        if (!jwtTokenProvider.isValid(refreshToken)) {
            throw new ApiException(ErrorCode.INVALID_REFRESH_TOKEN); // 401
        }

        Long userId = jwtTokenProvider.getUserId(refreshToken);

        // 2. SETNX 락 — 프론트 큐(isRefreshing)가 1차 직렬화, 서버에서 2차 방어.
        //    TTL 10초로 데드락 방지. 락 값은 요청별 UUID(소유자 표시).
        Optional<String> lockToken = refreshLock.tryLock(userId);
        if (lockToken.isEmpty()) {
            throw new ApiException(ErrorCode.REFRESH_IN_PROGRESS); // 409
        }

        try {
            // 3. 서버 보관본과 대조 — 로그아웃(삭제)되었거나 교체된 토큰이면 거부
            Object stored = redisTemplate.opsForValue().get(RedisKeys.refresh(userId));
            if (stored == null || !stored.equals(refreshToken)) {
                throw new ApiException(ErrorCode.REFRESH_SESSION_EXPIRED); // 401 (finally 에서 락은 해제된다)
            }

            // 4. 새 Access Token 발급 (refresh 는 그대로 유지)
            User user = userService.findOne(userId);
            String newAccessToken = jwtTokenProvider.createAccessToken(user.getId(), user.getRole());

            TokenResponse response = TokenResponse.builder()
                    .accessToken(newAccessToken)
                    .refreshToken(refreshToken)
                    .nickname(user.getName())
                    .role(user.getRole().name())
                    .build();
            return ResponseEntity.ok(response);
        } finally {
            // 5. 락 해제 — 내 UUID 일 때만 지운다(Lua). TTL 이 지나 다른 요청이 잡은 락은 건드리지 않는다.
            refreshLock.unlock(userId, lockToken.get());
        }
    }

    @GetMapping("/me")
    public ResponseEntity<TokenResponse.UserResponse> me(@AuthenticationPrincipal Long userId) {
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

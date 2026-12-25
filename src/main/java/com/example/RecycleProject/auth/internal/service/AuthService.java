package com.example.RecycleProject.auth.internal.service;

import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.dto.JoinRequest;
import com.example.RecycleProject.auth.internal.dto.JwtDTO.TokenResponse;
import com.example.RecycleProject.auth.internal.dto.LoginRequest;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.token.TokenStore;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;

/** 가입 · 로그인 · 로그아웃 · 토큰 재발급 흐름. HTTP 는 LoginController, 토큰 보관은 TokenStore 가 맡는다. */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserService userService;
    private final JwtTokenProvider jwtTokenProvider;
    private final TokenStore tokenStore;

    public void signup(JoinRequest request) {
        // 비밀번호 확인 로직
        if (!request.getPassword().equals(request.getPasswordCheck())) {
            throw new ApiException(ErrorCode.PASSWORD_MISMATCH); // 400 {code, message}
        }
        userService.join(request);
    }

    /*
        로그인 성공시에 토큰을 발급 받을수 있도록한다.
        1. 유저 검증
        2. 토큰생성
     */
    public TokenResponse login(LoginRequest request) {
        User user = userService.login(request);

        String accessToken = jwtTokenProvider.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId(), user.getRole(), user.getCompanyId());
        tokenStore.saveRefresh(user.getId(), refreshToken);

        return tokenResponse(user, accessToken, refreshToken);
    }

    /**
     * @param userId      인증된 사용자. 토큰이 만료·무효라 인증되지 않았으면 null
     * @param accessToken Authorization 헤더의 Bearer 토큰. 없으면 null
     */
    public void logout(Long userId, String accessToken) {
        // 0. 이미 로그아웃(블랙리스트)한 토큰이면 그 세션은 이미 끝났다. 아무것도 하지 않는다.
        //    여기서 refresh 를 지우면 그 사이 새로 로그인한 세션의 refresh 까지 지워 버린다.
        if (accessToken != null && tokenStore.isBlacklisted(accessToken)) {
            return;
        }

        // 1. Access Token 남은 만료시간만큼 블랙리스트 등록
        //    만료된 토큰이면 ExpiredJwtException이 발생할 수 있으므로 try-catch 처리
        if (accessToken != null) {
            try {
                long remainingSeconds = jwtTokenProvider.getRemainingSeconds(accessToken);
                if (remainingSeconds > 0) {
                    tokenStore.blacklist(accessToken, Duration.ofSeconds(remainingSeconds));
                }
            } catch (Exception e) {
                // 토큰이 이미 만료되었거나 유효하지 않으면 블랙리스트 등록 불필요
            }
        }

        // 2. Refresh Token 삭제 - userId가 null이면 토큰에서 직접 추출
        Long resolvedUserId = userId;
        if (resolvedUserId == null && accessToken != null) {
            try {
                resolvedUserId = jwtTokenProvider.getUserId(accessToken);
            } catch (Exception e) {
                // 토큰에서 userId 추출 실패 시 무시
            }
        }
        if (resolvedUserId != null) {
            tokenStore.deleteRefresh(resolvedUserId);
        }
    }

    /*
        Access Token 만료 시 재로그인 없이 새 Access Token 을 발급한다.
        1. refresh 서명/만료 검증 (실패 → 401 재로그인 유도)
        2. 락으로 동일 유저 동시 refresh 중복 처리 차단
        3. 서버 보관본과 대조 (로그아웃/탈취 교체 차단)
        4. 새 Access Token 발급 (refresh 는 회전하지 않고 기존 것 유지)
     */
    public TokenResponse refresh(String refreshToken) {
        // 1. 서명/만료 검증 — 만료되었거나 위조면 재발급 불가
        if (!jwtTokenProvider.isValid(refreshToken)) {
            throw new ApiException(ErrorCode.INVALID_REFRESH_TOKEN); // 401
        }

        Long userId = jwtTokenProvider.getUserId(refreshToken);

        // 2. 락 — 프론트 큐(isRefreshing)가 1차 직렬화, 서버에서 2차 방어.
        //    TTL 10초로 데드락 방지. 락 값은 요청별 UUID(소유자 표시).
        Optional<String> lockToken = tokenStore.tryLock(userId);
        if (lockToken.isEmpty()) {
            throw new ApiException(ErrorCode.REFRESH_IN_PROGRESS); // 409
        }

        try {
            // 3. 서버 보관본과 대조 — 로그아웃(삭제)되었거나 교체된 토큰이면 거부
            if (!tokenStore.matchesRefresh(userId, refreshToken)) {
                throw new ApiException(ErrorCode.REFRESH_SESSION_EXPIRED); // 401 (finally 에서 락은 해제된다)
            }

            // 4. 새 Access Token 발급 (refresh 는 그대로 유지)
            User user = userService.findOne(userId);
            String newAccessToken = jwtTokenProvider.createAccessToken(user.getId(), user.getRole(), user.getCompanyId());
            return tokenResponse(user, newAccessToken, refreshToken);
        } finally {
            // 5. 락 해제 — 내 UUID 일 때만 지운다. TTL 이 지나 다른 요청이 잡은 락은 건드리지 않는다.
            tokenStore.unlock(userId, lockToken.get());
        }
    }

    private TokenResponse tokenResponse(User user, String accessToken, String refreshToken) {
        TokenResponse.LoginCompany company = userService.findCompany(user)
                .map(c -> new TokenResponse.LoginCompany(c.id(), c.name(), c.role().name()))
                .orElse(null);
        return TokenResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .nickname(user.getName())
                .role(user.getRole().name())
                .user(new TokenResponse.LoginUser(user.getId(), user.getName(), user.getRole().name(), company))
                .build();
    }
}

package com.example.RecycleProject.auth.internal.service;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.UserNotFoundException;
import com.example.RecycleProject.auth.internal.dto.JoinRequest;
import com.example.RecycleProject.auth.internal.dto.JwtDTO.TokenResponse;
import com.example.RecycleProject.auth.internal.dto.LoginRequest;
import com.example.RecycleProject.auth.internal.jwt.JwtAuthenticationFilter;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.token.TokenStore;
import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 인증 흐름 단위 테스트. Redis · DB · Spring 컨텍스트 없이 가짜 TokenStore 로 돈다. */
class AuthServiceTest {

    private static final long USER_ID = 7L;

    private final UserService userService = mock(UserService.class);
    private final JwtTokenProvider jwt =
            new JwtTokenProvider("unit-test-only-key-unit-test-only-key-unit-test-only-key", 30, 14);
    private final FakeTokenStore tokenStore = new FakeTokenStore();
    private final AuthService authService = new AuthService(userService, jwt, tokenStore);

    private User user;

    @BeforeEach
    void setUp() {
        user = User.createUser("a@test.com", "hash", "닉네임");
        user.setId(USER_ID);
        when(userService.findOne(USER_ID)).thenReturn(user);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("가입: 비밀번호 확인이 다르면 PASSWORD_MISMATCH, 가입 처리로 넘어가지 않는다")
    void signupPasswordMismatch() {
        JoinRequest request = new JoinRequest();
        request.setPassword("password123!");
        request.setPasswordCheck("different123!");

        assertError(() -> authService.signup(request), ErrorCode.PASSWORD_MISMATCH);
        verify(userService, never()).join(any());
    }

    @Test
    @DisplayName("로그인: 토큰을 발급하고 refresh 를 보관한다")
    void loginStoresRefresh() {
        LoginRequest request = new LoginRequest();
        when(userService.login(request)).thenReturn(user);

        TokenResponse response = authService.login(request);

        assertThat(jwt.getUserId(response.getAccessToken())).isEqualTo(USER_ID);
        assertThat(tokenStore.refresh).containsEntry(USER_ID, response.getRefreshToken());
        assertThat(response.getNickname()).isEqualTo("닉네임");
        assertThat(response.getRole()).isEqualTo("USER");
    }

    @Test
    @DisplayName("재발급: 새 access 를 주고 refresh 는 그대로, 락은 풀린다")
    void refreshSuccess() {
        String refresh = savedRefresh();

        TokenResponse response = authService.refresh(refresh);

        assertThat(jwt.getUserId(response.getAccessToken())).isEqualTo(USER_ID);
        assertThat(response.getRefreshToken()).isEqualTo(refresh);
        assertThat(tokenStore.lockAcquired).isEqualTo(1);
        assertThat(tokenStore.locks).isEmpty();
    }

    @Test
    @DisplayName("재발급: 위조 토큰은 INVALID_REFRESH_TOKEN, 락을 잡지 않는다")
    void refreshInvalidToken() {
        assertError(() -> authService.refresh("not-a-jwt"), ErrorCode.INVALID_REFRESH_TOKEN);
        assertThat(tokenStore.lockAcquired).isZero();
    }

    @Test
    @DisplayName("재발급: 다른 요청이 락을 잡고 있으면 REFRESH_IN_PROGRESS, 남의 락은 그대로다")
    void refreshWhileLocked() {
        String refresh = savedRefresh();
        String others = tokenStore.tryLock(USER_ID).orElseThrow();

        assertError(() -> authService.refresh(refresh), ErrorCode.REFRESH_IN_PROGRESS);
        assertThat(tokenStore.locks).containsEntry(USER_ID, others);
    }

    @Test
    @DisplayName("재발급: 보관본이 없거나 다르면 REFRESH_SESSION_EXPIRED, 락은 풀린다")
    void refreshSessionExpired() {
        String refresh = jwt.createRefreshToken(USER_ID, Role.USER);
        assertError(() -> authService.refresh(refresh), ErrorCode.REFRESH_SESSION_EXPIRED);

        tokenStore.saveRefresh(USER_ID, "replaced");
        assertError(() -> authService.refresh(refresh), ErrorCode.REFRESH_SESSION_EXPIRED);

        assertThat(tokenStore.lockAcquired).isEqualTo(2);
        assertThat(tokenStore.locks).isEmpty();
    }

    @Test
    @DisplayName("재발급: 처리 중 예외가 나도 락은 풀린다")
    void refreshReleasesLockOnFailure() {
        String refresh = savedRefresh();
        when(userService.findOne(USER_ID)).thenThrow(new UserNotFoundException());

        assertError(() -> authService.refresh(refresh), ErrorCode.USER_NOT_FOUND);
        assertThat(tokenStore.locks).isEmpty();
    }

    @Test
    @DisplayName("로그아웃: access 를 남은 만료시간만큼 블랙리스트에 넣고 refresh 를 지운다")
    void logout() {
        savedRefresh();
        String access = jwt.createAccessToken(USER_ID, Role.USER);

        authService.logout(USER_ID, access);

        assertThat(tokenStore.blacklist.get(access)).isBetween(Duration.ofMinutes(29), Duration.ofMinutes(30));
        assertThat(tokenStore.refresh).isEmpty();
    }

    @Test
    @DisplayName("로그아웃: 인증된 사용자가 없으면 토큰에서 userId 를 꺼내고, 못 쓰는 토큰이면 조용히 끝난다")
    void logoutWithoutPrincipal() {
        savedRefresh();

        authService.logout(null, "not-a-jwt");
        authService.logout(null, null);
        assertThat(tokenStore.refresh).containsKey(USER_ID);
        assertThat(tokenStore.blacklist).isEmpty();

        authService.logout(null, jwt.createAccessToken(USER_ID, Role.USER));
        assertThat(tokenStore.refresh).isEmpty();
    }

    @Test
    @DisplayName("필터: 블랙리스트에 있는 토큰은 인증하지 않는다")
    void filterSkipsBlacklistedToken() throws Exception {
        String access = jwt.createAccessToken(USER_ID, Role.USER);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + access);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, tokenStore);

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(USER_ID);

        SecurityContextHolder.clearContext();
        tokenStore.blacklist(access, Duration.ofMinutes(1));
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private String savedRefresh() {
        String refresh = jwt.createRefreshToken(USER_ID, Role.USER);
        tokenStore.saveRefresh(USER_ID, refresh);
        return refresh;
    }

    private static void assertError(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static class FakeTokenStore implements TokenStore {
        final Map<Long, String> refresh = new HashMap<>();
        final Map<String, Duration> blacklist = new HashMap<>();
        final Map<Long, String> locks = new HashMap<>();
        int lockAcquired;

        @Override
        public void saveRefresh(Long userId, String refreshToken) {
            refresh.put(userId, refreshToken);
        }

        @Override
        public boolean matchesRefresh(Long userId, String refreshToken) {
            return refreshToken.equals(refresh.get(userId));
        }

        @Override
        public void deleteRefresh(Long userId) {
            refresh.remove(userId);
        }

        @Override
        public void blacklist(String accessToken, Duration ttl) {
            blacklist.put(accessToken, ttl);
        }

        @Override
        public boolean isBlacklisted(String accessToken) {
            return blacklist.containsKey(accessToken);
        }

        @Override
        public Optional<String> tryLock(Long userId) {
            if (locks.containsKey(userId)) return Optional.empty();
            String token = UUID.randomUUID().toString();
            locks.put(userId, token);
            lockAcquired++;
            return Optional.of(token);
        }

        @Override
        public boolean unlock(Long userId, String lockToken) {
            return locks.remove(userId, lockToken);
        }
    }
}

package com.example.RecycleProject.auth.internal.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import lombok.RequiredArgsConstructor;
import com.example.RecycleProject.auth.internal.token.TokenStore;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    // 사용자의 한번의 요청에 대해 한번만 실행되도록 보장 자원낭비 감소

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenStore tokenStore;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String token = resolveToken(request);

        // 블랙리스트 확인 - 로그아웃된 토큰이면 인증 처리 skip
        boolean isBlacklisted = token != null && tokenStore.isBlacklisted(token);

        if (token != null && !isBlacklisted && jwtTokenProvider.isValid(token)) {
            // 1. 토큰에서 Long 타입의 ID를 추출 (기존 getUserId 메서드 활용)
            Long userId = jwtTokenProvider.getUserId(token);

            // 2. 권한 설정 (토큰의 role 클레임 기반)
            String role = jwtTokenProvider.getRole(token);
            List<SimpleGrantedAuthority> authorities =
                    Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + role));

            // 3. 첫 번째 인자(Principal)로 userId(Long)를 전달
            // 이 값이 컨트롤러의 @AuthenticationPrincipal Long userId로 들어갑니다.
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(userId, null, authorities);
            // 4. 역할 · 소속 사업장 (인계서 당사자 검사용). principal 은 그대로 userId
            authentication.setDetails(new AuthenticatedActor(userId, Role.valueOf(role), jwtTokenProvider.getCompanyId(token)));

            SecurityContextHolder.getContext().setAuthentication(authentication);
        }

        filterChain.doFilter(request, response);
    }

    // Header에서 "Authorization": "Bearer {TOKEN}" 패턴을 찾아 토큰값만 추출
    //주어진 HttpServletRequest에서 토큰 정보를 추출하는 역할
    /*
     Authorization 헤더 읽기 -> Bearer 방식으로 저장하므로 Bearer 문자열을 제거후에 순수 JWT 문자열을 반환한다.
     */
    private String resolveToken(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
package com.example.RecycleProject.auth.internal.config;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.dto.ErrorResponse;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.RecycleProject.auth.internal.jwt.JwtAuthenticationFilter;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.token.TokenStore;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity // @PreAuthorize (인계서 API 의 역할 검사)
@RequiredArgsConstructor

//@EnableWebSecurity Spring Security 기능을 켜는 어노테이션
public class SecurityConfig {

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenStore tokenStore;
    private final ObjectMapper objectMapper;

    /*
        SecurityFilterChain 객체를 Spring 컨테이너에 등록한다.
        이제 Spring Security가 내가 정의한 이 규칙을 사용한다.
        -csrf.disable() : CSRF를 꺼주는 메서드, CSRF는 주로 “세션 기반 + 브라우저 쿠키 인증”에서
        문제되는 공격이므로 JWT token에서는 문제가 없음

        -sessionManagement STATELESS 세션을 만들거나 사용하지 말아라, token으로 하므로

        -authorizeHttpRequests 인가 설정 : 누가 어떤 URL에 접근이 가능한가? 유저기능과 관리자 기능을 나누기
        -addFilterBefore : 필터가 실행되기 전에 인증정보를 넣어두는것
        -http.build() 최종 빌드하여주기
     */
    // SecurityConfig.java 수정
    // SecurityConfig.java의 filterChain 메서드 부분 수정
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).permitAll()

                        // 모니터링: Prometheus 스크레이프용 actuator 엔드포인트 허용
                        //   (노출된 health/info/prometheus 만 응답, 그 외는 404)
                        .requestMatchers("/actuator/**").permitAll()

                        // 1. OPTIONS (Preflight) 허용
                        .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/api/trash-detail/**").permitAll()
                        // 배출 일정 등록은 공식 데이터 관리라 관리자만. 조회는 그대로 공개
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/schedules/save").hasRole(Role.ADMIN.name())
                        .requestMatchers("/api/schedules/**").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/regions").permitAll()

                        // 2. 게시판 조회는 인증 불필요, 작성/수정/삭제는 인증 필요
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/board", "/api/board/**").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/boardReply/**").permitAll()
                        .requestMatchers("/api/board/write").authenticated()
                        .requestMatchers("/api/board/**").authenticated()
                        .requestMatchers("/api/boardReply/**").authenticated()


                        // 3. 인증이 필요한 다른 경로들
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/api/user/region").authenticated()
                        .requestMatchers("/api/feedbacks/save").authenticated()
                        // 전체 문의 목록은 관리자 화면 전용
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/feedbacks/admin").hasRole(Role.ADMIN.name())

                        .anyRequest().authenticated()
                )
                // 미인증/만료 토큰으로 보호 자원 접근 시 기본 403 대신 401 을 반환한다.
                //   프론트(api.ts) 인터셉터가 401 을 감지해 refresh 재발급을 트리거하기 위함.
                .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, authException) -> {
                    response.setStatus(jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write("{\"error\":\"UNAUTHORIZED\",\"message\":\"인증이 필요하거나 토큰이 만료되었습니다.\"}");
                })
                // 로그인은 했지만 권한(관리자 등)이 모자라면 403 ACCESS_DENIED {code, message}
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    response.setStatus(jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write(objectMapper.writeValueAsString(ErrorResponse.of(ErrorCode.ACCESS_DENIED)));
                }))
                .addFilterBefore(new JwtAuthenticationFilter(jwtTokenProvider, tokenStore),
                        UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers.frameOptions(frame -> frame.disable()));

        return http.build();
    }

    //테스트용
    /*
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable()) // POST 테스트를 위해 CSRF 비활성화 (필수!)
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().permitAll() // 모든 요청을 로그인 없이 허용
                )
                .headers(headers -> headers.frameOptions(frame -> frame.disable())); // H2 Console 접근용

        return http.build();
    }
     */

    // SecurityConfig.java에 추가 권장
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of("http://localhost:3000")); // 프론트 포트
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
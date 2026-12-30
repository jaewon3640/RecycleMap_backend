package com.example.RecycleProject.tracking.internal.config;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 꺼져 있으면 tracking API 전부 503 TRACKING_DISABLED (계약 §3b-8).
 * 인터셉터라서 Security 의 401 다음, 본문 읽기(MALFORMED_REQUEST) · 404 · 403 · 400 보다 먼저 답한다.
 */
@Configuration
@RequiredArgsConstructor
class TrackingWebConfig implements WebMvcConfigurer {

    private final TrackingSettings settings;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (settings.enabled()) return;
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                throw new ApiException(ErrorCode.TRACKING_DISABLED);
            }
        }).addPathPatterns("/api/tracking/**");
    }
}

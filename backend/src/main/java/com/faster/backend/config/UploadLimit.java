package com.faster.backend.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerInterceptor;

import com.faster.backend.exception.BusinessException;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.RedisDailyCounterService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/** How many files one account may send per day, so nobody can fill the disk, and a log line for each refused one. */
@Slf4j
@Component
public class UploadLimit implements HandlerInterceptor {

    private final RedisDailyCounterService dailyCounter;
    private final AuthenticatedUserResolver authResolver;
    private final int maxPerDay;

    public UploadLimit(RedisDailyCounterService dailyCounter, AuthenticatedUserResolver authResolver,
            @Value("${app.upload.max-per-user-day:200}") int maxPerDay) {
        this.dailyCounter = dailyCounter;
        this.authResolver = authResolver;
        this.maxPerDay = maxPerDay;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!isUpload(request)) {
            return true;
        }
        Long userId = userId();
        if (userId != null && uploadsToday(userId) > maxPerDay) {
            log.warn("Upload refused: user {}, over {} today", userId, maxPerDay);
            throw new BusinessException("Too many pictures today. Please try again tomorrow.");
        }
        return true;
    }

    /** Many of these from one account: somebody is trying what gets through. */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
            Object handler, Exception ex) {
        if (isUpload(request) && response.getStatus() >= 400 && response.getStatus() < 500) {
            Object reason = request.getAttribute(DispatcherServlet.EXCEPTION_ATTRIBUTE);
            log.warn("Upload refused: user {}, {}, {}", userId(), request.getRequestURI(),
                    reason instanceof Exception e ? e.getMessage() : response.getStatus());
        }
    }

    private static boolean isUpload(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null && type.toLowerCase().startsWith("multipart/");
    }

    private Long userId() {
        return authResolver.resolveIdOrNull(SecurityContextHolder.getContext().getAuthentication());
    }

    private long uploadsToday(Long userId) {
        try {
            Long count = dailyCounter.incrementWithDailyWindow("uploads:userday:" + userId);
            return count == null ? 0 : count;
        } catch (RuntimeException e) {
            log.error("Upload counter unavailable, allowing the upload: {}", e.getMessage());
            return 0;
        }
    }
}

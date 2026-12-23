package com.flowcortex.community.web;

import com.flowcortex.community.application.CommunityProperties;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** With {@code flowcortex.community.enabled} off, every {@code /api/v1/community} request is refused with 503. */
@Component
class CommunitySwitchInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    private final ObjectProvider<CommunityProperties> properties;

    /** A web slice test loads every {@code WebMvcConfigurer} but not these properties; no community route runs there. */
    CommunitySwitchInterceptor(ObjectProvider<CommunityProperties> properties) {
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/community/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        CommunityProperties community = properties.getIfAvailable();
        if (community == null || !community.enabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("feature.turnedOff"));
        }
        return true;
    }
}

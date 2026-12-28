package com.quang.business_service.config;

import com.quang.common.configuration.RequestIdInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RequestIdInterceptor())
                .excludePathPatterns("/auth/token", "/auth/introspect","/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**");
    }
}

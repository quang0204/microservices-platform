package com.quang.identity_service.configuration;

import com.quang.common.configuration.RequestIdInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RequestIdInterceptor())
                .excludePathPatterns(
                        "/api/v1/auth/**", "/api/v1/customers/**", "/api/v1/admin/**",
                        "/internal/**", "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**");
    }
}

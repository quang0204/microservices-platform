package com.quang.identity_service.configuration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jboss.logging.MDC;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

public class RequestIdInterceptor implements HandlerInterceptor {
    public static final String REQUEST_ID_HEADER = "X-Request-ID";
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,Object handler) throws  IOException {
        String requestId = request.getHeader(REQUEST_ID_HEADER);
        //check xem có header k
        if(requestId == null||requestId.isBlank()){
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json;charset=utf-8");
            response.getWriter().write("""
                    {"code": 400, "message": "Missing required header: X-Request-Id"}
                    """);
            return false;
        }
        MDC.put("requestId", requestId);
        request.setAttribute("requestId",requestId);
        return true;
    }
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex){
        MDC.remove("requestId");
    }
}
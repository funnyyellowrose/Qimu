package com.echocyan.qimu.framework.observability;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.Set;

/** 发布维护开关仅拦截业务写入，后台任务须同时通过独立开关停领并排空。 */
@Component
@Order(-200)
public class ReadOnlyFilter extends OncePerRequestFilter {
    private final boolean readOnly;
    private final tools.jackson.databind.json.JsonMapper json;
    public ReadOnlyFilter(@Value("${operations.read-only:false}") boolean readOnly,tools.jackson.databind.json.JsonMapper json){this.readOnly=readOnly;this.json=json;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        if(readOnly && request.getRequestURI().startsWith("/api/")
                && !Set.of("GET","HEAD","OPTIONS").contains(request.getMethod())
                && !Set.of("/api/v1/auth/login","/api/v1/auth/logout").contains(request.getRequestURI())) {
            response.setStatus(503);response.setHeader("Retry-After","30");response.setContentType("application/json");
            response.getWriter().write(json.writeValueAsString(com.echocyan.qimu.common.result.Result.fail(
                    com.echocyan.qimu.common.exception.CommonErrorCode.MAINTENANCE,"Service maintenance")));return;
        }
        chain.doFilter(request,response);
    }
}

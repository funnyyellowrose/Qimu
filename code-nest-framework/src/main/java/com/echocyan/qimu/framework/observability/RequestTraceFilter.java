package com.echocyan.qimu.framework.observability;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** 不记录 URL、查询串、凭证和请求体，客户端凭响应头定位日志。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTraceFilter extends OncePerRequestFilter {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(RequestTraceFilter.class);
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        try(var trace=TraceContext.open(request.getHeader("X-Request-ID"))) {
            response.setHeader("X-Request-ID",TraceContext.current());
            try {chain.doFilter(request,response);}
            finally {LOG.info("http.completed method={} status={}",request.getMethod(),response.getStatus());}
        }
    }
}

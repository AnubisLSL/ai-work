package com.example.assignment.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTraceFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestTraceFilter.class);
    private static final Pattern SAFE_TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String supplied = request.getHeader("X-Request-Id");
        String traceId = supplied != null && SAFE_TRACE_ID.matcher(supplied).matches()
                ? supplied : UUID.randomUUID().toString().replace("-", "");
        long startedAt = System.nanoTime();
        MDC.put("traceId", traceId);
        response.setHeader("X-Request-Id", traceId);
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException ex) {
            log.error("http.request.failed method={} path={} elapsedMs={} errorType={}", request.getMethod(),
                    request.getRequestURI(), elapsedMs(startedAt), ex.getClass().getSimpleName(), ex);
            throw ex;
        } finally {
            log.info("http.request.completed method={} path={} status={} elapsedMs={}", request.getMethod(),
                    request.getRequestURI(), response.getStatus(), elapsedMs(startedAt));
            MDC.remove("traceId");
        }
    }

    private long elapsedMs(long startedAt) { return (System.nanoTime() - startedAt) / 1_000_000; }
}

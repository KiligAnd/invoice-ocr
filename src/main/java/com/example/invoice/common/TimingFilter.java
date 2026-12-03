package com.example.invoice.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 请求耗时打点过滤器
 * 入口记录请求开始时间（此时multipart body尚未解析 上传耗时从这里起算）
 * 收尾统计端到端耗时与响应写出耗时（响应体序列化+网络写回）
 */
@Slf4j
@Component
public class TimingFilter extends OncePerRequestFilter {

    public static final String ATTR_REQUEST_START = "timing_request_start";
    public static final String ATTR_SERVICE_END = "timing_service_end";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        long start = System.currentTimeMillis();
        request.setAttribute(ATTR_REQUEST_START, start);
        try {
            filterChain.doFilter(request, response);
        } finally {
            long endToEnd = System.currentTimeMillis() - start;
            // service_end 由Controller在业务处理完成后写入 二者之差即响应写出耗时
            Object serviceEnd = request.getAttribute(ATTR_SERVICE_END);
            if (serviceEnd != null) {
                long responseMs = System.currentTimeMillis() - (long) serviceEnd;
                log.info("请求{} {} 端到端耗时={}ms 响应写出={}ms",
                        request.getMethod(), request.getRequestURI(), endToEnd, responseMs);
            }
        }
    }
}

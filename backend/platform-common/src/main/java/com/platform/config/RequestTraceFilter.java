package com.platform.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/** 为代理请求及异步派发设置并清理请求追踪上下文. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class RequestTraceFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Trace-Id";
    public static final String ATTRIBUTE = RequestTraceFilter.class.getName() + ".id";
    private static final Pattern ID = Pattern.compile("[0-9a-f]{32}");

    /** 静态代理覆盖外部请求头, 直接内部请求缺少有效值时生成新编号. */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String trace = (String) request.getAttribute(ATTRIBUTE);
        if (trace == null) {
            String incoming = request.getHeader(HEADER);
            trace =
                    incoming != null && ID.matcher(incoming).matches()
                            ? incoming
                            : UUID.randomUUID().toString().replace("-", "");
            request.setAttribute(ATTRIBUTE, trace);
        }
        response.setHeader(HEADER, trace);
        try (MDC.MDCCloseable context = MDC.putCloseable("traceId", trace)) {
            chain.doFilter(request, response);
        }
    }

    /** 重新派发共享请求属性, 不从线程池继承其他请求的追踪编号. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    /** 容器错误派发继续使用原请求编号. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}

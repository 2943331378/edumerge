package com.edumerge.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.edumerge.ai.model.ModelContextHolder;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 为每个请求注入 traceId 和 userId 到 MDC，
 * 使所有日志行自动携带请求链路标识，便于 ELK/Loki 检索。
 *
 * <p>同时把当前用户写入 {@code ModelContextHolder}（请求级模型路由上下文），
 * 供并行 LLM 分批生成时跨线程携带（见 ModelContextHolder#wrap）。
 *
 * <p><b>顺序为什么是 -50 而不是最高优先级</b>：要读到认证信息，必须排在
 * Spring Security 过滤器链（默认 order=-100）之后；之前的写法放在
 * {@code HIGHEST_PRECEDENCE}，导致 {@code getAuthentication()} 恒为 null，
 * MDC.userId 与模型上下文从未真正生效过。
 */
@Component
@Order(-50)
public class MdcTraceFilter extends OncePerRequestFilter {

    private static final String TRACE_ID = "traceId";
    private static final String USER_ID = "userId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = request.getHeader("X-Request-Id");
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        MDC.put(TRACE_ID, traceId);
        response.setHeader("X-Request-Id", traceId);

        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof com.edumerge.security.AuthUser authUser) {
                MDC.put(USER_ID, String.valueOf(authUser.getUserId()));
                ModelContextHolder.setUserId(authUser.getUserId());
            }
            filterChain.doFilter(request, response);
        } finally {
            MDC.clear();
            ModelContextHolder.clear();
        }
    }
}

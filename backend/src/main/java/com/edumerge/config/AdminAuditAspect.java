package com.edumerge.config;

import com.edumerge.common.result.Result;
import com.edumerge.entity.SystemLog;
import com.edumerge.mapper.SystemLogMapper;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.bind.annotation.PathVariable;

import java.time.LocalDateTime;
import java.util.Arrays;

/**
 * 管理员操作审计切面 — Admin* 控制器的写操作落库 system_logs。
 *
 * 此前管理操作仅打日志（不易追溯），本切面补齐"操作人/动作/参数/结果/耗时"的持久化审计。
 * 审计写入失败绝不影响业务（整体 try-catch）；GET 查询类操作不记录。
 */
@Slf4j
@Aspect
@Component
public class AdminAuditAspect {

    /** request_data 截断长度：防止大对象把日志表撑爆 */
    private static final int MAX_REQUEST_DATA_LENGTH = 2000;

    @Autowired
    private SystemLogMapper systemLogMapper;

    @Autowired
    private ObjectMapper objectMapper;

    @Around("within(com.edumerge.controller.Admin*)")
    public Object auditAdminOperations(ProceedingJoinPoint pjp) throws Throwable {
        long start = System.currentTimeMillis();

        // 查询类操作不产生副作用，不落审计
        HttpServletRequest request = currentRequest();
        boolean isRead = request != null && "GET".equalsIgnoreCase(request.getMethod());

        Object result;
        Integer status = 200;
        String errorMessage = null;
        try {
            result = pjp.proceed();
            if (result instanceof Result<?> r && r.getCode() != null && r.getCode() != 0) {
                status = r.getCode();
            }
        } catch (Throwable ex) {
            status = 500;
            errorMessage = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            throw ex;
        } finally {
            if (!isRead) {
                saveAuditLog(pjp, request, status, errorMessage, System.currentTimeMillis() - start);
            }
        }
        return result;
    }

    private void saveAuditLog(ProceedingJoinPoint pjp, HttpServletRequest request,
                              Integer status, String errorMessage, long durationMs) {
        try {
            MethodSignature signature = (MethodSignature) pjp.getSignature();
            String action = signature.getDeclaringType().getSimpleName() + "." + signature.getName();

            SystemLog entry = SystemLog.builder()
                    .userId(safeUserId())
                    .action(action)
                    .resourceType(request != null
                            ? request.getMethod() + " " + request.getRequestURI() : null)
                    .resourceId(extractPathVariableId(signature, pjp.getArgs()))
                    .requestData(summarizeArgs(pjp.getArgs()))
                    .status(status)
                    .errorMessage(errorMessage)
                    .ipAddress(request != null ? request.getRemoteAddr() : null)
                    .userAgent(request != null ? request.getHeader("User-Agent") : null)
                    .durationMs(durationMs)
                    .createdAt(LocalDateTime.now())
                    .build();
            systemLogMapper.insert(entry);
        } catch (Exception e) {
            // 审计失败不影响业务主流程
            log.warn("[审计] 管理操作审计落库失败: {}", e.getMessage());
        }
    }

    /** 取第一个 Long 型 @PathVariable 参数作为资源ID */
    private Long extractPathVariableId(MethodSignature signature, Object[] args) {
        try {
            var paramAnnos = signature.getMethod().getParameterAnnotations();
            for (int i = 0; i < args.length; i++) {
                boolean hasPathVariable = paramAnnos.length > i
                        && Arrays.stream(paramAnnos[i]).anyMatch(a -> a instanceof PathVariable);
                if (hasPathVariable && args[i] instanceof Long id) {
                    return id;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String summarizeArgs(Object[] args) {
        if (args == null || args.length == 0) return null;
        try {
            String json = objectMapper.writeValueAsString(args);
            return json.length() > MAX_REQUEST_DATA_LENGTH
                    ? json.substring(0, MAX_REQUEST_DATA_LENGTH) : json;
        } catch (Exception e) {
            String text = Arrays.toString(args);
            return text.length() > MAX_REQUEST_DATA_LENGTH
                    ? text.substring(0, MAX_REQUEST_DATA_LENGTH) : text;
        }
    }

    private Long safeUserId() {
        try {
            return SecurityUtils.getCurrentUserId();
        } catch (Exception e) {
            return null;
        }
    }

    private HttpServletRequest currentRequest() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }
}

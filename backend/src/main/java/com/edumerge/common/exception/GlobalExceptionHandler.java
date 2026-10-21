package com.edumerge.common.exception;

import com.edumerge.ai.CircuitBreaker;
import com.edumerge.common.result.Result;
import com.edumerge.common.result.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.io.IOException;
import java.util.stream.Collectors;

import static com.edumerge.common.util.ErrorMessages.internal;
import static com.edumerge.common.util.ErrorMessages.traceRef;

/**
 * 全局异常处理器
 * 统一处理所有 REST 接口抛出的异常，确保返回格式一致
 *
 * <p><b>对外消息边界</b>：4xx 业务异常的消息是给用户看的（如「文档不存在」「文件大小超限」），
 * 原样返回；5xx 只返回「通用描述 + 错误编号」，<b>绝不回显 {@code e.getMessage()}</b> ——
 * 它可能携带 SQL 片段、服务器绝对路径、内网地址端口、第三方 API 原始报文。
 * 排查靠错误编号（traceId，与日志/MDC、响应头 X-Request-Id 一致）去捞日志。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务异常 (BusinessException)
     * 业务逻辑中主动抛出的异常
     *
     * 状态码映射：业务 code 携带 4xx/5xx 语义时按其返回（前端 request() 同时判 res.ok 与 code，
     * 非 2xx 分支读取 body.message 展示，已确认兼容）；4001~4012 一律 400。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<?>> handleBusinessException(BusinessException e) {
        log.warn("业务异常: code={}, message={}", e.getCode(), e.getMessage());
        int httpStatus = resolveHttpStatus(e.getCode());
        return ResponseEntity
                .status(httpStatus)
                .body(Result.fail(e.getCode(), e.getMessage()));
    }

    /**
     * 配额服务：仅用于「前置条件不满足」时退还本次预扣。
     *
     * <p>字段注入而非构造器注入：本类会被单测直接 {@code new} 出来（见 GlobalExceptionHandlerTest），
     * 强制构造器参数会打断那些只验证文案边界的用例。生产容器中该 bean 必定存在。
     */
    @Autowired(required = false)
    /* package-private：同包测试要注入 mock 验证退费链路 */ com.edumerge.quota.QuotaService quotaService;

    /**
     * 处理前置条件不满足（PreconditionFailedException）。
     *
     * <p>模型一次都没调用，就没有成本，预扣的额度必须退回去——否则用户看到
     * "请先上传文档"的同时额度却少了，会认为系统在骗额度。
     *
     * <p>退费额度取本次实际扣减（{@code min(used, cost)}），且取一次即清除标记，
     * 异常链路上抛不会重复退。
     */
    @ExceptionHandler(PreconditionFailedException.class)
    public ResponseEntity<Result<?>> handlePreconditionFailed(PreconditionFailedException e) {
        refundChargedQuota();
        log.info("前置条件不满足（已退还预扣）: {}", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(e.getCode(), e.getMessage()));
    }

    private void refundChargedQuota() {
        if (quotaService != null) {
            quotaService.refundCurrentRequest();
        }
    }

    /**
     * 处理计量设施不可用 (QuotaUnavailableException)。
     *
     * <p>必须排在 {@link BusinessException} 之前由 Spring 按最具体类型匹配（无需手工排序，
     * 但语义上要清楚）：这是 5xx 技术故障，绝不能复用 402，否则 Redis 抖一下用户就看到
     * "去升级 Pro"的付费墙，把基础设施问题说成收费问题。
     */
    @ExceptionHandler(com.edumerge.quota.QuotaUnavailableException.class)
    public ResponseEntity<Result<?>> handleQuotaUnavailable(com.edumerge.quota.QuotaUnavailableException e) {
        log.error("配额服务不可用: reason={}", e.getDetail().get("reason"));
        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Result.fail(e.getCode(), e.getMessage(), e.getDetail()));
    }

    /**
     * 处理配额 / 能力墙拒绝 (QuotaExceededException)
     *
     * <p>与普通业务异常的区别：错误体要带结构化 detail（reason / used / limit / resetAt / upgradeUrl），
     * 前端据此渲染付费墙而不是"操作失败"提示。HTTP 状态固定 402，绝不用 429——
     * 429 会被前端、网关、监控统一当技术故障重试。
     */
    @ExceptionHandler(com.edumerge.quota.QuotaExceededException.class)
    public ResponseEntity<Result<?>> handleQuotaExceeded(com.edumerge.quota.QuotaExceededException e) {
        log.info("配额拒绝: code={}, reason={}, message={}",
                e.getCode(), e.getDetail().get("reason"), e.getMessage());
        return ResponseEntity
                .status(HttpStatus.PAYMENT_REQUIRED)
                .body(Result.fail(e.getCode(), e.getMessage(), e.getDetail()));
    }

    /** 业务错误码 → HTTP 状态码（保持 code 原值随 body 透出） */
    private int resolveHttpStatus(Integer code) {
        if (code == null) return HttpStatus.BAD_REQUEST.value();
        int c = code;
        if (c == 401) return HttpStatus.UNAUTHORIZED.value();
        if (c == 402) return HttpStatus.PAYMENT_REQUIRED.value();
        if (c == 403) return HttpStatus.FORBIDDEN.value();
        if (c == 404) return HttpStatus.NOT_FOUND.value();
        // 402xx 业务码（配额/付费墙）统一走 402，语义为「需要付费/额度」
        if (c >= 40200 && c < 40300) return HttpStatus.PAYMENT_REQUIRED.value();
        if (c >= 500 && c < 600) return HttpStatus.INTERNAL_SERVER_ERROR.value();
        // 其余业务码（400/4001~4012 等）按 400 客户端错误处理
        return HttpStatus.BAD_REQUEST.value();
    }

    /**
     * 处理认证异常 (AuthenticationException)
     * SecurityUtils.getCurrentUserId() 未认证时抛出
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Result<?>> handleAuthenticationException(AuthenticationException e) {
        log.warn("认证异常: {}", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .body(Result.fail(ResultCode.UNAUTHORIZED.getCode(), "未登录或登录已过期，请重新登录"));
    }

    /**
     * 处理 HTTP 状态码异常 (ResponseStatusException)
     * 如 verifyOwnership() 抛出的 403
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Result<?>> handleResponseStatusException(ResponseStatusException e) {
        log.warn("HTTP 异常: status={}, message={}", e.getStatusCode(), e.getReason());
        return ResponseEntity
                .status(e.getStatusCode())
                .body(Result.fail(e.getStatusCode().value(), e.getReason() != null ? e.getReason() : "请求错误"));
    }

    /**
     * 处理熔断器异常 (CircuitBreakerOpenException)
     * AI 模型 API 连续失败时触发
     */
    @ExceptionHandler(CircuitBreaker.CircuitBreakerOpenException.class)
    public ResponseEntity<Result<?>> handleCircuitBreakerOpenException(CircuitBreaker.CircuitBreakerOpenException e) {
        log.warn("熔断器异常: {}", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Result.fail(503, "AI 服务暂时不可用，请稍后重试"));
    }

    /**
     * 处理参数验证异常 (MethodArgumentNotValidException)
     * 在 @Valid 验证不通过时触发
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<?>> handleMethodArgumentNotValidException(MethodArgumentNotValidException e) {
        BindingResult bindingResult = e.getBindingResult();
        String errorMessage = bindingResult.getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));

        // 参数校验同样发生在模型调用之前（AI 端点的 @Valid），扣掉的额度要退回去
        refundChargedQuota();
        log.warn("参数验证异常: {}", errorMessage);
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.INVALID_PARAMETER.getCode(), errorMessage));
    }

    /**
     * 处理类型不匹配异常 (MethodArgumentTypeMismatchException)
     * 如：期望 Integer 但收到 String
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<?>> handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e) {
        String requiredType = e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "未知类型";
        String errorMessage = String.format("参数类型错误: %s 应为 %s", e.getName(), requiredType);
        log.warn(errorMessage);
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.INVALID_PARAMETER.getCode(), errorMessage));
    }

    /**
     * 处理请求体不可读异常 (HttpMessageNotReadableException)
     * JSON 格式错误、枚举值不合法等
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<?>> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        // 请求体都没解析出来，自然没有模型调用，预扣要退
        refundChargedQuota();
        log.warn("请求体不可读: {}", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.INVALID_REQUEST.getCode(), "请求体格式错误，请检查参数"));
    }

    /**
     * 处理请求方法不支持异常 (HttpRequestMethodNotSupportedException)
     * 如 GET 请求访问了仅支持 POST 的端点
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<?>> handleHttpRequestMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        String errorMessage = String.format("不支持的请求方法: %s，支持: %s",
                e.getMethod(), e.getSupportedHttpMethods());
        log.warn(errorMessage);
        return ResponseEntity
                .status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(Result.fail(405, errorMessage));
    }

    /**
     * 处理 404 异常 (NoHandlerFoundException)
     * 当请求的路由不存在时触发
     */
    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<Result<?>> handleNoHandlerFoundException(NoHandlerFoundException e) {
        String errorMessage = String.format("请求的资源不存在: %s %s", e.getHttpMethod(), e.getRequestURL());
        log.warn(errorMessage);
        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(Result.fail(ResultCode.NOT_FOUND.getCode(), errorMessage));
    }

    /**
     * 处理 IllegalArgumentException
     * 通常由非法参数触发
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Result<?>> handleIllegalArgumentException(IllegalArgumentException e) {
        log.warn("非法参数异常: {}", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.INVALID_PARAMETER.getCode(),
                        e.getMessage() != null ? e.getMessage() : "非法参数"));
    }

    /**
     * 处理 NullPointerException
     * 空指针异常（不应该在生产环境出现）—— 不向前端透出堆栈/表达式细节
     */
    @ExceptionHandler(NullPointerException.class)
    public ResponseEntity<Result<?>> handleNullPointerException(NullPointerException e) {
        log.error("空指针异常 [trace={}]", traceRef(), e);
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.error(internal()));
    }

    /**
     * 处理文件上传大小超限异常
     * 当上传文件超过 spring.servlet.multipart.max-file-size 时触发
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Result<?>> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e) {
        log.warn("文件上传超限: {}", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Result.fail("文件大小超过限制（最大 50MB），请压缩后重试"));
    }

    /**
     * 处理 IO 异常 (IOException)
     * 文件上传、下载等操作失败时触发 —— 异常消息含磁盘路径，不得回显
     */
    @ExceptionHandler(IOException.class)
    public ResponseEntity<Result<?>> handleIOException(IOException e) {
        log.error("IO 异常 [trace={}]: {}", traceRef(), e.getMessage(), e);
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.error(internal()));
    }

    /**
     * 处理其他所有异常 (Throwable)
     * 作为兜底方案，捕获所有未被特殊处理的异常
     *
     * <p>只回错误编号不回消息：即使异常来自第三方库，也绝不能把内部细节变成
     * 前端可见的 JSON（与 {@code server.error.include-message: never} 保持一致）。
     */
    @ExceptionHandler(Throwable.class)
    public ResponseEntity<Result<?>> handleThrowable(Throwable e) {
        log.error("未知异常 [trace={}]", traceRef(), e);
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.error(internal()));
    }
}

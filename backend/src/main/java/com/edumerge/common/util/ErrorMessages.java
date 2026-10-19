package com.edumerge.common.util;

import org.slf4j.MDC;

/**
 * 对外错误文案构造器 —— 单点定义「什么能透给用户，什么只能进日志」。
 *
 * <p>5xx 一律走 {@link #internal()}：只给通用描述 + 可检索的错误编号（traceId），
 * 不回显异常原始消息。异常细节（SQL 片段、磁盘路径、内网地址、第三方报文）
 * 只有日志能看，通过错误编号关联。
 */
public final class ErrorMessages {

    private ErrorMessages() {
    }

    /** 当前请求的日志检索编号，由 MdcTraceFilter 注入；异步/定时任务内可能为空 */
    public static String traceRef() {
        String traceId = MDC.get("traceId");
        return traceId != null && !traceId.isBlank() ? traceId : "-";
    }

    /** 5xx 对外统一文案 */
    public static String internal() {
        return "系统异常，请稍后重试（错误编号：" + traceRef() + "）";
    }
}

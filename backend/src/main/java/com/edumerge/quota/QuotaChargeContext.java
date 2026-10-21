package com.edumerge.quota;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 一次请求"扣了多少费"的请求级上下文。
 *
 * <p><b>为什么需要它</b>：扣费发生在过滤器（请求刚进来时），而业务校验在控制器/服务层。
 * 服务发现"用户还没有资料""文档还没处理完"这类<b>前置条件不满足</b>时，模型一次都没调用，
 * 但钱已经扣了。要把这笔钱退回去，异常处理器必须知道"这个请求扣了哪个动作"。
 *
 * <p><b>只用于补偿，不用于绕过</b>：只有 {@link PreconditionFailedException} 会走退费，
 * 且退费额度来自本次实际扣减（{@code min(used, cost)}），不存在"失败即免单"的套利空间——
 * 因为反复触发前置失败的人，始终拿不到生成结果，额度也只是原样退回。
 */
public final class QuotaChargeContext {

    /** 请求属性：本次已扣费的 QuotaKind 名称 */
    public static final String ATTR_CHARGED_KIND = QuotaChargeContext.class.getName() + ".chargedKind";

    private QuotaChargeContext() {
    }

    /** 标记本次请求已扣费（过滤器扣减成功后调用） */
    public static void markCharged(HttpServletRequest request, QuotaKind kind) {
        if (request != null && kind != null) {
            request.setAttribute(ATTR_CHARGED_KIND, kind.name());
        }
    }

    /**
     * 取出本次请求已扣费的动作并清除标记。
     *
     * <p>取完即清：一次扣费最多退一次，异常链路上抛时不会重复退。
     */
    public static QuotaKind takeChargedKind() {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return null;
        }
        HttpServletRequest request = attrs.getRequest();
        Object value = request.getAttribute(ATTR_CHARGED_KIND);
        if (value == null) {
            return null;
        }
        request.removeAttribute(ATTR_CHARGED_KIND);
        try {
            return QuotaKind.valueOf(String.valueOf(value));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

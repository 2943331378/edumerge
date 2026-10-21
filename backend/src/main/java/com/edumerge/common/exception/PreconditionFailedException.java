package com.edumerge.common.exception;

/**
 * 前置条件不满足（模型一次都没调用，请求就失败了）。
 *
 * <p><b>与普通业务异常的区别</b>：这类失败发生时<b>没有任何 token 产生</b>，
 * 但配额已经在过滤器层扣掉了。如果不退，用户会看到"请先上传文档"的同时额度少了一截——
 * 这是最伤信任的一类扣费：用户什么都没得到，还要为系统的提示买单。
 *
 * <p>因此统一由 {@code GlobalExceptionHandler} 处理：返回原样 400 文案 + 退还本次预扣。
 *
 * <p><b>不要用它表示"生成失败"</b>：模型调用之后的成功/失败（超时、解析失败、供应商错误）
 * 已经有了真实成本，那不是前置失败，退了等于失败免单。
 */
public class PreconditionFailedException extends BusinessException {

    /** 4013：接在 ResultCode 现有 4001~4012 之后，HTTP 仍按 400 返回 */
    public static final int CODE = 4013;

    public PreconditionFailedException(String message) {
        super(CODE, message);
    }
}

package com.tongji.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tongji.auth.verification.VerificationScene;

/**
 * 发送验证码响应。
 * <p>
 * 返回规范化后的账号、场景，以及验证码有效期（秒）。
 *
 * @param identifier    规范化后的标识（手机号 / 邮箱）
 * @param scene         发送场景
 * @param expireSeconds 有效期（秒）
 * @param devCode       仅开发模式（auth.verification.dev-echo=true）下回显的验证码；
 *                      生产环境为 null，且因为 {@link JsonInclude} 不会出现在 JSON 中
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SendCodeResponse(
        String identifier,
        VerificationScene scene,
        int expireSeconds,
        String devCode
) {
}

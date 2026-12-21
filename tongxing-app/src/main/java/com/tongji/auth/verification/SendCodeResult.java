package com.tongji.auth.verification;

/**
 * 发送验证码结果。
 * <p>
 * 返回规范化账号、发送场景与验证码有效期（秒）。
 *
 * @param identifier    规范化后的标识（手机号 / 邮箱）
 * @param scene         发送场景
 * @param expireSeconds 有效期（秒）
 * @param devCode       仅开发模式（auth.verification.dev-echo=true）下回显的验证码，生产环境恒为 null
 */
public record SendCodeResult(String identifier,
                             VerificationScene scene,
                             int expireSeconds,
                             String devCode
) {
}

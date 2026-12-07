package com.echocyan.qimu.user.service.impl;

import com.echocyan.qimu.framework.ratelimit.RateLimitedException;
import com.echocyan.qimu.framework.ratelimit.SlidingWindowRateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** 与 IP 配额分开，以账号标识限制短窗口尝试，不永久锁号。 */
@Component
public class AccountLoginGuard {

    private final SlidingWindowRateLimiter limiter;
    private final boolean enabled;
    private final int limit;

    public AccountLoginGuard(SlidingWindowRateLimiter limiter,
                             @Value("${rate-limit.enabled:true}") boolean enabled,
                             @Value("${account-security.login-per-minute:10}") int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("账号登录限额必须大于零");
        }
        this.limiter = limiter;
        this.enabled = enabled;
        this.limit = limit;
    }

    public void check(String username) {
        if (!enabled) {
            return;
        }
        long wait = limiter.tryAcquire(List.of(new SlidingWindowRateLimiter.Quota(
                "login-account:" + fingerprint(username), limit, Duration.ofMinutes(1))));
        if (wait > 0) {
            throw new RateLimitedException(Math.ceilDiv(wait, 1000));
        }
    }

    static String fingerprint(String username) {
        try {
            byte[] canonical = username.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

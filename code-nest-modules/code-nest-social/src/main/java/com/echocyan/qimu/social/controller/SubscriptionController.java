package com.echocyan.qimu.social.controller;

import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.ratelimit.RateLimit;
import com.echocyan.qimu.social.service.FollowService;
import com.echocyan.qimu.social.vo.SubscriptionVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 当前用户对作者的提醒偏好。 */
@RestController
@RequestMapping("/users/{id}/subscription")
@RequiredArgsConstructor
public class SubscriptionController {
    private final FollowService follows;
    public record Settings(@NotNull Boolean enabled, @NotNull @Min(0) Integer version) { }
    @GetMapping public Result<SubscriptionVO> get(@PathVariable long id) {
        return Result.ok(follows.subscription(AuthContext.currentUserId(),id));
    }
    @PutMapping @RateLimit("follow-per-minute")
    public Result<SubscriptionVO> put(@PathVariable long id,@Valid @RequestBody Settings settings) {
        return Result.ok(follows.setSubscription(AuthContext.currentUserId(),id,settings.enabled(),settings.version()));
    }
}

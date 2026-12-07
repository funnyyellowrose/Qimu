package com.echocyan.qimu.framework.mq;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.common.result.PageResult;
import com.echocyan.qimu.framework.auth.AuthContext;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/messages")
@RequiredArgsConstructor
@SaCheckPermission("ops:replay")
public class OutboxOperationsController {
    private final OutboxOperations operations;

    @GetMapping
    public Result<PageResult<OutboxOperations.Summary>> list(@RequestParam(required=false) OutboxStatus status,
            @RequestParam(defaultValue="1") @Min(1) long page,
            @RequestParam(defaultValue="20") @Min(1) @Max(50) long size) {
        return Result.ok(operations.list(AuthContext.currentUserId(), status, page, size));
    }

    @PostMapping("/{id}/replay")
    public Result<Void> replay(@PathVariable long id) {
        operations.replay(AuthContext.currentUserId(), id);
        return Result.ok();
    }
}

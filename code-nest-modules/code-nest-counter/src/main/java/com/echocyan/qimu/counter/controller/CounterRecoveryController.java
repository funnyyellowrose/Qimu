package com.echocyan.qimu.counter.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.counter.service.CounterRecoveryService;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/admin/counters/recovery")
@RequiredArgsConstructor
@SaCheckPermission("ops:replay")
public class CounterRecoveryController {
    private final CounterRecoveryService recovery;
    private final ProjectionGate gate;

    @GetMapping public Result<Map<String,Object>> status() {
        var state=recovery.status(AuthContext.currentUserId());
        return Result.ok(Map.of("control",state,"unacknowledged",gate.unacknowledged(state.recoveryId())));
    }
    @PostMapping("/start") public Result<Long> start() {
        return Result.ok(recovery.start(AuthContext.currentUserId()));
    }
    @PostMapping("/advance") public Result<ProjectionGate.State> advance() {
        return Result.ok(recovery.advance(AuthContext.currentUserId()));
    }
    @PostMapping("/instances/{id}/retire") public Result<Void> retire(@PathVariable String id) {
        recovery.retire(AuthContext.currentUserId(),id);
        return Result.ok();
    }
}

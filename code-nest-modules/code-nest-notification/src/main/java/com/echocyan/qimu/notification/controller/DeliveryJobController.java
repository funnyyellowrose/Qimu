package com.echocyan.qimu.notification.controller;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.notification.service.DeliveryJobService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/admin/delivery-jobs")
@SaCheckPermission("ops:replay")
@RequiredArgsConstructor
public class DeliveryJobController {
    private final DeliveryJobService jobs;
    @GetMapping public Result<List<DeliveryJobService.Job>> list(@RequestParam(defaultValue="20") @Min(1) @Max(50) int size){return Result.ok(jobs.list(AuthContext.currentUserId(),size));}
    @GetMapping("/{id}") public Result<DeliveryJobService.Job> get(@PathVariable long id){return Result.ok(jobs.detail(AuthContext.currentUserId(),id));}
    @PostMapping("/{id}/pause") public Result<Void> pause(@PathVariable long id){jobs.operate(AuthContext.currentUserId(),id,"pause");return Result.ok();}
    @PostMapping("/{id}/resume") public Result<Void> resume(@PathVariable long id){jobs.operate(AuthContext.currentUserId(),id,"resume");return Result.ok();}
    @PostMapping("/{id}/retry") public Result<Void> retry(@PathVariable long id){jobs.operate(AuthContext.currentUserId(),id,"retry");return Result.ok();}
}

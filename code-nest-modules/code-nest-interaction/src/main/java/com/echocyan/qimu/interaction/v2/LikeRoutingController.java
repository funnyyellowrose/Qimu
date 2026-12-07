package com.echocyan.qimu.interaction.v2;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.interaction.likes.LikeMigration;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/articles/{id}/like-route")
@SaCheckPermission("ops:replay")
public class LikeRoutingController {
    private final LikeMigration migration;
    private final com.echocyan.qimu.interaction.likes.LikeInbox inbox;

    @PostMapping("/repair/{user}/{key}")
    public Result<Void> repair(@PathVariable long id,@PathVariable long user,@PathVariable String key) {
        inbox.repair(id,user,key);
        return Result.ok();
    }
    @PostMapping("/activate")
    public Result<Long> activate(@PathVariable long id) { return Result.ok(migration.activate(id)); }
    @PostMapping("/freeze")
    public Result<Void> freeze(@PathVariable long id) { migration.freeze(id); return Result.ok(); }
    @PostMapping("/resume")
    public Result<Void> resume(@PathVariable long id) { migration.resume(id); return Result.ok(); }
}

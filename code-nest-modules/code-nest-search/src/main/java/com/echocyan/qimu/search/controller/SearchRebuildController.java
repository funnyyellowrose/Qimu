package com.echocyan.qimu.search.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.*;
import com.echocyan.qimu.search.service.ArticleIndex;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/admin/search/rebuilds")
@SaCheckPermission("ops:replay")
@RequiredArgsConstructor
public class SearchRebuildController {
    private final ArticleIndex index;
    private final PermissionGuard permissions;
    private final JdbcTemplate jdbc;
    public record Job(Long id,String status,String sourceIndices,String targetIndex,long imported,String errorType,LocalDateTime createdAt,LocalDateTime finishedAt) { }

    @PostMapping public Result<ArticleIndex.RebuildResult> rebuild() {
        long actor=AuthContext.currentUserId();permissions.require(actor,"ops:replay");
        return Result.ok(index.rebuild(actor).orElseThrow(() -> new BizException(CommonErrorCode.CONFLICT)));
    }
    @GetMapping public Result<List<Job>> list(@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
        permissions.require(AuthContext.currentUserId(),"ops:replay");
        return Result.ok(jdbc.query("SELECT * FROM search_rebuild_job ORDER BY id DESC LIMIT ?",(r,n) -> new Job(r.getLong("id"),r.getString("status"),r.getString("source_indices"),r.getString("target_index"),r.getLong("imported"),r.getString("error_type"),r.getObject("created_at",LocalDateTime.class),r.getObject("finished_at",LocalDateTime.class)),size));
    }
}

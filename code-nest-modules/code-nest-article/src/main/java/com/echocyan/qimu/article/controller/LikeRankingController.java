package com.echocyan.qimu.article.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import com.echocyan.qimu.article.service.LikeRankingService;
import com.echocyan.qimu.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/rankings/articles/likes")
@RequiredArgsConstructor
public class LikeRankingController {
    private final LikeRankingService ranking;
    @SaIgnore
    @GetMapping
    @Operation(summary="实时点赞总榜",description="可见且至少一赞的 Top100；同分按文章 ID 降序；updatedAt 为投影更新时间毫秒。维护或就绪标记丢失返回 503。")
    public Result<LikeRankingService.Board> top(@RequestParam(defaultValue="100") @Min(1) @Max(100) int size){return Result.ok(ranking.top(size));}
}

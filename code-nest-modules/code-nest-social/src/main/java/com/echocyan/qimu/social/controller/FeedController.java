package com.echocyan.qimu.social.controller;

import com.echocyan.qimu.article.api.ArticleItem;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.social.service.FeedStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 关注 Feed 动态流控制器。
 * <p>
 * 提供当前登录用户的关注作者文章 Feed 游标分页流查询接口。
 */
@Tag(name = "Feed")
@RestController
@RequestMapping("/feed")
@RequiredArgsConstructor
public class FeedController {

    private final FeedStore feedStore;

    /**
     * 游标分页查询当前用户的关注 Feed 动态流。
     *
     * @param cursor 上一页返回的下一页游标（首次查询为 {@code null}）
     * @param size   分页大小（默认 20，最小 1，最大 50）
     * @return 包含已发布文章简要卡片及下一页游标的统一响应体
     */
    @Operation(summary = "关注 Feed", description = "当前关注作者的可见文章，按发布时间和 ID 倒序；cursor 为不透明字符串；最近候选最多 500，末尾游标可继续查 history")
    @GetMapping
    public Result<com.echocyan.qimu.common.result.TimelinePage<ArticleItem>> feed(@RequestParam(required = false) String cursor,
                                                  @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return Result.ok(feedStore.read(AuthContext.currentUserId(), cursor, size));
    }
    @GetMapping("/history")
    @Operation(summary="关注历史",description="显式主库历史查询，最多 1000 个当前关注作者，每页 1–50；复用 Feed 的发布时间/ID 游标")
    public Result<com.echocyan.qimu.common.result.TimelinePage<ArticleItem>> history(@RequestParam(required=false) String cursor,
            @RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
        return Result.ok(feedStore.history(AuthContext.currentUserId(),cursor,size));
    }
}

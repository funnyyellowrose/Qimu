package com.echocyan.qimu.article.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.article.service.ArticleService;
import com.echocyan.qimu.article.service.CommentService;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 文章、评论处置同时在 HTTP 与 Service 检查许可。 */
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@SaCheckPermission("article:moderate")
public class ContentModerationController {
    private final ArticleService articles;
    private final CommentService comments;

    public record Decision(@Min(0) int version, @NotBlank @Size(max=500) String reason) { }

    @PostMapping("/articles/{id}/hide")
    public Result<Void> hideArticle(@PathVariable long id, @Valid @RequestBody Decision decision) {
        articles.moderate(id, AuthContext.currentUserId(), decision.version(), true, decision.reason());
        return Result.ok();
    }

    @PostMapping("/articles/{id}/restore")
    public Result<Void> restoreArticle(@PathVariable long id, @Valid @RequestBody Decision decision) {
        articles.moderate(id, AuthContext.currentUserId(), decision.version(), false, decision.reason());
        return Result.ok();
    }

    @PostMapping("/comments/{id}/hide")
    public Result<Void> hideComment(@PathVariable long id, @Valid @RequestBody Decision decision) {
        comments.moderate(id, AuthContext.currentUserId(), decision.version(), true, decision.reason());
        return Result.ok();
    }

    @PostMapping("/comments/{id}/restore")
    public Result<Void> restoreComment(@PathVariable long id, @Valid @RequestBody Decision decision) {
        comments.moderate(id, AuthContext.currentUserId(), decision.version(), false, decision.reason());
        return Result.ok();
    }
}

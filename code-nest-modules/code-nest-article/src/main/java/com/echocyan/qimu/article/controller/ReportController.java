package com.echocyan.qimu.article.controller;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.article.service.ReportService;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.ratelimit.RateLimit;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequiredArgsConstructor
public class ReportController {
    private final ReportService reports;
    public record Submission(@NotNull @Pattern(regexp="ARTICLE|COMMENT") String targetType,@NotNull @Positive Long targetId,
                             @NotNull @Pattern(regexp="SPAM|ABUSE|OTHER") String reason,@Size(max=500) String detail) { }
    public record Decision(@Min(0) int version,@NotNull @Pattern(regexp="HIDE|REJECT") String outcome,@NotBlank @Size(max=500) String note) { }
    @PostMapping("/reports") @RateLimit("report-per-minute")
    public Result<ReportService.Report> submit(@Valid @RequestBody Submission request) {
        return Result.ok(reports.submit(AuthContext.currentUserId(),request.targetType(),request.targetId(),request.reason(),request.detail()));
    }
    @GetMapping("/reports/{id}") public Result<ReportService.Report> own(@PathVariable @Positive long id) {return Result.ok(reports.own(AuthContext.currentUserId(),id));}
    @GetMapping("/admin/reports") @SaCheckPermission("report:handle")
    public Result<List<ReportService.Report>> list(@RequestParam(required=false) Long before,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {return Result.ok(reports.list(AuthContext.currentUserId(),before,size));}
    @PostMapping("/admin/reports/{id}/decision") @SaCheckPermission("report:handle")
    public Result<Void> resolve(@PathVariable @Positive long id,@Valid @RequestBody Decision request) {
        reports.resolve(AuthContext.currentUserId(),id,request.version(),request.outcome(),request.note());return Result.ok();
    }
}

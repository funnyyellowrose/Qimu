package com.echocyan.qimu.article.controller;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.article.service.TaxonomyService;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/admin/taxonomy/{kind}")
@SaCheckPermission("taxonomy:manage")
@RequiredArgsConstructor
public class TaxonomyAdminController {
    private final TaxonomyService taxonomy;
    public record Request(@NotBlank @Size(max=32) String name,@NotNull Boolean enabled,@Min(0) Integer sort,@Min(0) Integer version) { }
    @GetMapping public Result<List<TaxonomyService.Item>> list(@PathVariable String kind,@RequestParam(required=false) Long before,@RequestParam(defaultValue="50") @Min(1) @Max(100) int size) {
        return Result.ok(taxonomy.list(AuthContext.currentUserId(),kind,before,size));
    }
    @PostMapping public Result<TaxonomyService.Item> create(@PathVariable String kind,@Valid @RequestBody Request request) {
        return Result.ok(taxonomy.save(AuthContext.currentUserId(),kind,null,request.name(),request.enabled(),request.sort()==null?0:request.sort(),0));
    }
    @PutMapping("/{id}") public Result<TaxonomyService.Item> update(@PathVariable String kind,@PathVariable @Positive long id,@Valid @RequestBody Request request) {
        if(request.version()==null)throw new com.echocyan.qimu.common.exception.BizException(com.echocyan.qimu.common.exception.CommonErrorCode.BAD_REQUEST);
        return Result.ok(taxonomy.save(AuthContext.currentUserId(),kind,id,request.name(),request.enabled(),request.sort()==null?0:request.sort(),request.version()));
    }
}

package com.echocyan.qimu.user.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.echocyan.qimu.common.result.PageResult;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.audit.AuditLog;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.user.dto.AssignPermissionsRequest;
import com.echocyan.qimu.user.dto.AssignRolesRequest;
import com.echocyan.qimu.user.dto.CreateRoleRequest;
import com.echocyan.qimu.user.service.AccountAdminService;
import com.echocyan.qimu.user.vo.AdminUserVO;
import com.echocyan.qimu.user.vo.PermissionVO;
import com.echocyan.qimu.user.vo.RoleVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "账号与权限管理")
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AccountAdminController {

    private final AccountAdminService accounts;

    @Operation(summary = "角色及权限配置")
    @SaCheckPermission("role:manage")
    @GetMapping("/roles")
    public Result<List<RoleVO>> roles() {
        return Result.ok(accounts.roles(AuthContext.currentUserId()));
    }

    @Operation(summary = "权限目录")
    @SaCheckPermission("permission:read")
    @GetMapping("/permissions")
    public Result<List<PermissionVO>> permissions() {
        return Result.ok(accounts.permissions(AuthContext.currentUserId()));
    }

    @Operation(summary = "创建自定义角色")
    @SaCheckPermission("role:manage")
    @PostMapping("/roles")
    public Result<Map<String, Long>> createRole(@Valid @RequestBody CreateRoleRequest request) {
        return Result.ok(Map.of("id", accounts.createRole(AuthContext.currentUserId(), request)));
    }

    @Operation(summary = "更新角色权限", description = "USER 与 ADMIN 基础权限不可修改")
    @SaCheckPermission("role:manage")
    @PutMapping("/roles/{id}/permissions")
    public Result<Void> assignPermissions(@PathVariable long id, @Valid @RequestBody AssignPermissionsRequest request) {
        accounts.assignPermissions(AuthContext.currentUserId(), id, request.permissionCodes());
        return Result.ok();
    }

    @Operation(summary = "替换用户附加角色", description = "始终保留 USER；不能撤销最后一名有效管理员")
    @SaCheckPermission("role:assign")
    @PutMapping("/users/{id}/roles")
    public Result<Void> assignRoles(@PathVariable long id, @Valid @RequestBody AssignRolesRequest request) {
        accounts.assignRoles(AuthContext.currentUserId(), id, request.roleCodes());
        return Result.ok();
    }

    @Operation(summary = "封禁账号", description = "持久状态及凭证版本生效，旧会话拒绝访问")
    @SaCheckPermission("user:ban")
    @PostMapping("/users/{id}/ban")
    public Result<Void> ban(@PathVariable long id) {
        accounts.setBanned(AuthContext.currentUserId(), id, true);
        return Result.ok();
    }

    @Operation(summary = "解封账号", description = "需重新登录，旧会话不复活")
    @SaCheckPermission("user:ban")
    @PostMapping("/users/{id}/unban")
    public Result<Void> unban(@PathVariable long id) {
        accounts.setBanned(AuthContext.currentUserId(), id, false);
        return Result.ok();
    }

    @Operation(summary = "分页查询账号", description = "不返回密码哈希与凭证")
    @SaCheckPermission("user:read")
    @GetMapping("/users")
    public Result<PageResult<AdminUserVO>> users(@RequestParam(defaultValue = "1") @Min(1) @Max(100000) long page,
                                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return Result.ok(accounts.users(AuthContext.currentUserId(), page, size));
    }

    @Operation(summary = "查看脱敏审计记录")
    @SaCheckPermission("audit:read")
    @GetMapping("/audit-logs")
    public Result<List<AuditLog>> audits(@RequestParam(required = false) Long beforeId,
                                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.ok(accounts.audits(AuthContext.currentUserId(), beforeId, size));
    }
}

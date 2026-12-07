package com.echocyan.qimu.user.controller;

import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AccountSessions;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.ratelimit.RateLimit;
import com.echocyan.qimu.user.dto.ChangePasswordRequest;
import com.echocyan.qimu.user.service.AccountAdminService;
import com.echocyan.qimu.user.service.RoleService;
import com.echocyan.qimu.user.vo.AccessVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "账号安全")
@RestController
@RequiredArgsConstructor
public class AccountSecurityController {

    private final AccountAdminService accounts;
    private final RoleService roles;

    @Operation(summary = "当前账号的角色与权限")
    @GetMapping("/users/me/access")
    public Result<AccessVO> access() {
        long id = AuthContext.currentUserId();
        return Result.ok(new AccessVO(roles.roles(id), roles.permissions(id)));
    }

    @Operation(summary = "修改密码", description = "成功后所有设备须重新登录")
    @RateLimit("password-change-per-minute")
    @PostMapping("/auth/password/change")
    public Result<Void> password(@Valid @RequestBody ChangePasswordRequest request) {
        accounts.changePassword(AuthContext.currentUserId(), request.oldPassword(), request.newPassword());
        return Result.ok();
    }

    @Operation(summary = "我的有效设备会话", description = "设备标识不包含 token 原文")
    @GetMapping("/users/me/sessions")
    public Result<List<AccountSessions.Device>> sessions() {
        return Result.ok(accounts.sessions(AuthContext.currentUserId()));
    }

    @Operation(summary = "撤销我的指定设备会话")
    @RateLimit("session-revoke-per-minute")
    @PostMapping("/users/me/sessions/{id}/revoke")
    public Result<Void> revoke(@PathVariable @Pattern(regexp = "^[a-f0-9-]{36}$") String id) {
        accounts.revokeDevice(AuthContext.currentUserId(), id);
        return Result.ok();
    }
}

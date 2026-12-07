package com.echocyan.qimu.user.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import com.echocyan.qimu.common.result.PageResult;
import com.echocyan.qimu.framework.audit.AuditLog;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.framework.auth.AccountSessions;
import com.echocyan.qimu.user.api.UserErrorCode;
import com.echocyan.qimu.user.dto.CreateRoleRequest;
import com.echocyan.qimu.user.dto.RegisterRequest;
import com.echocyan.qimu.user.entity.Role;
import com.echocyan.qimu.user.entity.User;
import com.echocyan.qimu.user.service.AccountAdminService;
import com.echocyan.qimu.user.service.RoleService;
import com.echocyan.qimu.user.service.UserService;
import com.echocyan.qimu.user.vo.AdminUserVO;
import com.echocyan.qimu.user.vo.PermissionVO;
import com.echocyan.qimu.user.vo.RoleVO;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/** 管理权限在业务事务内再次检查，保护非 HTTP 调用和并发撤权。 */
@Service
@RequiredArgsConstructor
public class AccountAdminServiceImpl implements AccountAdminService {

    private final UserService users;
    private final RoleService roles;
    private final AuditLogService audit;
    private final AccountSessions sessions;
    private final Validator validator;

    @Override
    @Transactional
    public long initialize(String username, String password) {
        if (!validator.validate(new RegisterRequest(username, password)).isEmpty()) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "初始化账号格式不合法");
        }
        roles.lockChanges();
        if (roles.assignedAdministrators() != 0) {
            throw new BizException(UserErrorCode.BOOTSTRAP_UNAVAILABLE);
        }
        // 只创建全新账号，绝不按用户名提升已有账号。
        User user = users.register(username, password);
        roles.replaceUserRoles(user.getId(), Set.of("ADMIN"));
        audit.record(user.getId(), "ADMIN_INITIALIZED", "USER", user.getId().toString());
        return user.getId();
    }

    @Override
    public List<RoleVO> roles(long operatorId) {
        requirePermission(operatorId, "role:manage");
        return roles.catalog();
    }

    @Override
    public List<PermissionVO> permissions(long operatorId) {
        requirePermission(operatorId, "permission:read");
        return roles.permissionCatalog();
    }

    @Override
    @Transactional
    public long createRole(long operatorId, CreateRoleRequest request) {
        roles.lockChanges();
        requirePermission(operatorId, "role:manage");
        Role role = new Role();
        role.setCode(request.code());
        role.setName(request.name());
        try {
            roles.save(role);
        } catch (DuplicateKeyException e) {
            throw new BizException(UserErrorCode.ROLE_CODE_TAKEN);
        }
        audit.record(operatorId, "ROLE_CREATED", "ROLE", role.getId().toString());
        return role.getId();
    }

    @Override
    @Transactional
    public void assignRoles(long operatorId, long userId, Set<String> codes) {
        roles.lockChanges();
        requirePermission(operatorId, "role:assign");
        User target = users.lockAccount(userId);
        if ("ACTIVE".equals(target.getStatus()) && roles.roles(userId).contains("ADMIN")
                && !codes.contains("ADMIN") && roles.activeAdministrators() <= 1) {
            throw new BizException(UserErrorCode.LAST_ADMINISTRATOR);
        }
        roles.replaceUserRoles(userId, codes);
        audit.record(operatorId, "USER_ROLES_CHANGED", "USER", String.valueOf(userId));
    }

    @Override
    @Transactional
    public void assignPermissions(long operatorId, long roleId, Set<String> codes) {
        roles.lockChanges();
        requirePermission(operatorId, "role:manage");
        roles.replacePermissions(roleId, codes);
        audit.record(operatorId, "ROLE_PERMISSIONS_CHANGED", "ROLE", String.valueOf(roleId));
    }

    @Override
    @Transactional
    public void setBanned(long operatorId, long userId, boolean banned) {
        roles.lockChanges();
        requirePermission(operatorId, "user:ban");
        User target = users.lockAccount(userId);
        String status = banned ? "BANNED" : "ACTIVE";
        if (status.equals(target.getStatus())) {
            return;
        }
        if (banned && roles.roles(userId).contains("ADMIN") && roles.activeAdministrators() <= 1) {
            throw new BizException(UserErrorCode.LAST_ADMINISTRATOR);
        }
        users.lambdaUpdate().eq(User::getId, userId).set(User::getStatus, status)
                .set(User::getAuthVersion, Math.addExact(target.getAuthVersion(), 1L)).update(new User());
        audit.record(operatorId, banned ? "USER_BANNED" : "USER_UNBANNED", "USER", String.valueOf(userId));
        sessions.revokeAllAfterCommit(userId);
    }

    @Override
    public PageResult<AdminUserVO> users(long operatorId, long page, long size) {
        requirePermission(operatorId, "user:read");
        var result = users.lambdaQuery().select(User::getId, User::getUsername, User::getNickname, User::getStatus)
                .orderByDesc(User::getId).page(new Page<>(page, size));
        return new PageResult<>(result.getRecords().stream()
                .map(u -> new AdminUserVO(u.getId(), u.getUsername(), u.getNickname(), u.getStatus())).toList(),
                result.getTotal(), page, size);
    }

    @Override
    public List<AuditLog> audits(long operatorId, Long beforeId, int size) {
        requirePermission(operatorId, "audit:read");
        return audit.lambdaQuery().lt(beforeId != null, AuditLog::getId, beforeId)
                .orderByDesc(AuditLog::getId).last("LIMIT " + size).list();
    }

    @Override
    @Transactional
    public void changePassword(long userId, String oldPassword, String newPassword) {
        users.changePassword(userId, oldPassword, newPassword);
        audit.record(userId, "PASSWORD_CHANGED", "USER", String.valueOf(userId));
        sessions.revokeAllAfterCommit(userId);
    }

    @Override
    public List<AccountSessions.Device> sessions(long userId) {
        requireActive(userId);
        return sessions.list(userId);
    }

    @Override
    @Transactional
    public void revokeDevice(long userId, String deviceId) {
        requireActive(userId);
        audit.record(userId, "DEVICE_REVOKED", "SESSION", deviceId);
        sessions.revoke(userId, deviceId);
    }

    private void requireActive(long userId) {
        User user = users.getById(userId);
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            throw new BizException(CommonErrorCode.UNAUTHORIZED);
        }
    }

    private void requirePermission(long operatorId, String permission) {
        requireActive(operatorId);
        if (!roles.permissions(operatorId).contains(permission)) {
            throw new BizException(CommonErrorCode.FORBIDDEN);
        }
    }
}

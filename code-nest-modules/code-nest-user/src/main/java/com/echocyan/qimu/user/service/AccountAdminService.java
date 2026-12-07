package com.echocyan.qimu.user.service;

import com.echocyan.qimu.common.result.PageResult;
import com.echocyan.qimu.framework.audit.AuditLog;
import com.echocyan.qimu.framework.auth.AccountSessions;
import com.echocyan.qimu.user.api.AdministratorBootstrapApi;
import com.echocyan.qimu.user.dto.CreateRoleRequest;
import com.echocyan.qimu.user.vo.AdminUserVO;
import com.echocyan.qimu.user.vo.PermissionVO;
import com.echocyan.qimu.user.vo.RoleVO;

import java.util.List;
import java.util.Set;

public interface AccountAdminService extends AdministratorBootstrapApi {
    List<RoleVO> roles(long operatorId);
    List<PermissionVO> permissions(long operatorId);
    long createRole(long operatorId, CreateRoleRequest request);
    void assignRoles(long operatorId, long userId, Set<String> codes);
    void assignPermissions(long operatorId, long roleId, Set<String> codes);
    void setBanned(long operatorId, long userId, boolean banned);
    PageResult<AdminUserVO> users(long operatorId, long page, long size);
    List<AuditLog> audits(long operatorId, Long beforeId, int size);
    void changePassword(long userId, String oldPassword, String newPassword);
    List<AccountSessions.Device> sessions(long userId);
    void revokeDevice(long userId, String deviceId);
}

package com.echocyan.qimu.user.service;

import com.baomidou.mybatisplus.spring.service.IService;
import com.echocyan.qimu.user.entity.Role;
import com.echocyan.qimu.user.vo.PermissionVO;
import com.echocyan.qimu.user.vo.RoleVO;

import java.util.List;
import java.util.Set;

public interface RoleService extends IService<Role> {
    void lockChanges();
    List<String> roles(long userId);
    List<String> permissions(long userId);
    List<RoleVO> catalog();
    List<PermissionVO> permissionCatalog();
    void grantDefault(long userId);
    void replaceUserRoles(long userId, Set<String> codes);
    void replacePermissions(long roleId, Set<String> codes);
    long activeAdministrators();
    long assignedAdministrators();
}

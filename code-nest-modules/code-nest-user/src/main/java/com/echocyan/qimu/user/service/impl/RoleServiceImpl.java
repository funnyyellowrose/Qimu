package com.echocyan.qimu.user.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import com.echocyan.qimu.user.entity.Role;
import com.echocyan.qimu.user.mapper.RoleMapper;
import com.echocyan.qimu.user.service.RoleService;
import com.echocyan.qimu.user.vo.PermissionVO;
import com.echocyan.qimu.user.vo.RoleVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class RoleServiceImpl extends ServiceImpl<RoleMapper, Role> implements RoleService {

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockChanges() {
        baseMapper.lockSecurityChanges();
    }

    @Override
    public List<String> roles(long userId) {
        return baseMapper.roles(userId);
    }

    @Override
    public List<String> permissions(long userId) {
        return baseMapper.permissions(userId);
    }

    @Override
    public List<RoleVO> catalog() {
        return lambdaQuery().orderByAsc(Role::getCode).list().stream()
                .map(r -> new RoleVO(r.getId(), r.getCode(), r.getName(), baseMapper.rolePermissions(r.getId())))
                .toList();
    }

    @Override
    public List<PermissionVO> permissionCatalog() {
        return baseMapper.permissionCatalog();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void grantDefault(long userId) {
        baseMapper.grant(userId, 1);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replaceUserRoles(long userId, Set<String> codes) {
        Set<String> effective = new HashSet<>(codes);
        effective.add("USER");
        List<Role> targets = lambdaQuery().in(Role::getCode, effective).list();
        if (targets.size() != effective.size()) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "包含不存在的角色");
        }
        baseMapper.clearUserRoles(userId);
        targets.forEach(role -> baseMapper.grant(userId, role.getId()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replacePermissions(long roleId, Set<String> codes) {
        Role role = getById(roleId);
        if (role == null) {
            throw new BizException(CommonErrorCode.NOT_FOUND);
        }
        if (Set.of("ADMIN", "USER").contains(role.getCode())) {
            throw new BizException(CommonErrorCode.FORBIDDEN, "基础用户与管理员角色的权限不可修改");
        }
        Set<String> known = permissionCatalog().stream().map(PermissionVO::code).collect(java.util.stream.Collectors.toSet());
        if (!known.containsAll(codes)) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "包含不存在的权限");
        }
        baseMapper.clearRolePermissions(roleId);
        codes.forEach(code -> baseMapper.grantPermission(roleId, code));
    }

    @Override
    public long activeAdministrators() {
        return baseMapper.activeAdministrators();
    }

    @Override
    public long assignedAdministrators() {
        return baseMapper.assignedAdministrators();
    }
}

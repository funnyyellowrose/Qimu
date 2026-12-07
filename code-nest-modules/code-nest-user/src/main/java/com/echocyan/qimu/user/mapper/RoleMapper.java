package com.echocyan.qimu.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.echocyan.qimu.user.entity.Role;
import com.echocyan.qimu.user.vo.PermissionVO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 角色聚合及其关联表全部位于 user 模块，不做跨模块联表。 */
@Mapper
public interface RoleMapper extends BaseMapper<Role> {

    @Select("SELECT id FROM security_guard WHERE id=1 FOR UPDATE")
    int lockSecurityChanges();

    @Select("SELECT r.code FROM role r JOIN user_role ur ON ur.role_id=r.id WHERE ur.user_id=#{userId} ORDER BY r.code")
    List<String> roles(long userId);

    @Select("SELECT DISTINCT p.code FROM permission p JOIN role_permission rp ON rp.permission_id=p.id "
            + "JOIN user_role ur ON ur.role_id=rp.role_id WHERE ur.user_id=#{userId} ORDER BY p.code")
    List<String> permissions(long userId);

    @Select("SELECT p.code FROM permission p JOIN role_permission rp ON rp.permission_id=p.id "
            + "WHERE rp.role_id=#{roleId} ORDER BY p.code")
    List<String> rolePermissions(long roleId);

    @Select("SELECT code,name FROM permission ORDER BY code")
    List<PermissionVO> permissionCatalog();

    @Insert("INSERT INTO user_role (user_id,role_id) VALUES (#{userId},#{roleId})")
    int grant(@Param("userId") long userId, @Param("roleId") long roleId);

    @Delete("DELETE FROM user_role WHERE user_id=#{userId}")
    int clearUserRoles(long userId);

    @Delete("DELETE FROM role_permission WHERE role_id=#{roleId}")
    int clearRolePermissions(long roleId);

    @Insert("INSERT INTO role_permission (role_id,permission_id) "
            + "SELECT #{roleId},id FROM permission WHERE code=#{code}")
    int grantPermission(@Param("roleId") long roleId, @Param("code") String code);

    @Select("SELECT COUNT(DISTINCT u.id) FROM `user` u JOIN user_role ur ON ur.user_id=u.id "
            + "JOIN role r ON r.id=ur.role_id WHERE r.code='ADMIN' AND u.status='ACTIVE'")
    long activeAdministrators();

    @Select("SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id=ur.role_id WHERE r.code='ADMIN'")
    long assignedAdministrators();
}

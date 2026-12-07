package com.echocyan.qimu.user.service.impl;

import com.echocyan.qimu.framework.auth.AccountSecurityProvider;
import com.echocyan.qimu.user.entity.User;
import com.echocyan.qimu.user.service.RoleService;
import com.echocyan.qimu.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 安全状态始终查询主库，不使用资料缓存。 */
@Component
@RequiredArgsConstructor
public class UserSecurityProvider implements AccountSecurityProvider {

    private final UserService users;
    private final RoleService roles;

    @Override
    public State find(long userId) {
        User user = users.lambdaQuery().select(User::getId, User::getStatus, User::getAuthVersion)
                .eq(User::getId, userId).one();
        return user == null ? null : new State("ACTIVE".equals(user.getStatus()), user.getAuthVersion());
    }

    @Override
    public List<String> roles(long userId) {
        return roles.roles(userId);
    }

    @Override
    public List<String> permissions(long userId) {
        return roles.permissions(userId);
    }
}

package com.echocyan.qimu.user.service.impl;

import com.echocyan.qimu.framework.cache.TwoLevelCache;
import com.echocyan.qimu.user.api.UserApi;
import com.echocyan.qimu.user.api.UserBrief;
import com.echocyan.qimu.user.convert.UserConverter;
import com.echocyan.qimu.user.entity.User;
import com.echocyan.qimu.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户模块对外门面服务实现。
 * <p>
 * 基于两级缓存提供用户简要信息的批量读取，未命中时回源数据库并转换为 {@link UserBrief}。
 */
@Service
@RequiredArgsConstructor
class UserApiImpl implements UserApi {

    private final UserService userService;
    private final UserConverter userConverter;
    private final TwoLevelCache<UserBrief> briefCache;

    @Override
    public Map<Long, UserBrief> getBriefs(Collection<Long> userIds) {
        return briefCache.getAll(userIds, ids -> userService.listByIds(ids)
                .stream()
                .map(userConverter::toBrief)
                .collect(Collectors.toMap(UserBrief::id, Function.identity())));
    }

    @Override
    public boolean exists(long userId) {
        return userService.lambdaQuery().eq(User::getId, userId).exists();
    }
}

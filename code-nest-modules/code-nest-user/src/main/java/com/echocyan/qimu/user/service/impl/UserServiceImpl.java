package com.echocyan.qimu.user.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.counter.api.CounterApi;
import com.echocyan.qimu.counter.api.CounterMetric;
import com.echocyan.qimu.counter.api.CounterTarget;
import com.echocyan.qimu.counter.api.Counts;
import com.echocyan.qimu.framework.cache.TwoLevelCache;
import com.echocyan.qimu.user.api.UserBrief;
import com.echocyan.qimu.user.api.UserErrorCode;
import com.echocyan.qimu.user.convert.UserConverter;
import com.echocyan.qimu.user.dto.UpdateProfileRequest;
import com.echocyan.qimu.user.entity.User;
import com.echocyan.qimu.user.mapper.UserMapper;
import com.echocyan.qimu.user.service.UserService;
import com.echocyan.qimu.user.service.RoleService;
import com.echocyan.qimu.user.vo.UserCountsVO;
import com.echocyan.qimu.user.vo.UserProfileVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 用户业务服务实现类。
 * <p>
 * 处理用户注册、凭证校验、用户资料与多维度计数聚合、资料覆盖更新与缓存失效。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final String dummyPasswordHash = passwordEncoder.encode("dummy-credential-comparison");

    private final UserConverter userConverter;
    private final CounterApi counterApi;
    private final TwoLevelCache<UserBrief> briefCache;
    private final RoleService roles;
    private final com.echocyan.qimu.media.api.MediaApi media;

    @Override
    @Transactional
    public User register(String username, String password) {
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setNickname(username);
        user.setStatus("ACTIVE");
        user.setAuthVersion(0L);
        try {
            save(user);
        } catch (DuplicateKeyException e) {
            throw new BizException(UserErrorCode.USERNAME_TAKEN);
        }
        roles.grantDefault(user.getId());
        return user;
    }

    @Override
    public User authenticate(String username, String password) {
        User user = lambdaQuery().eq(User::getUsername, username).one();
        boolean matches = passwordEncoder.matches(password, user == null ? dummyPasswordHash : user.getPasswordHash());
        if (user == null || !matches
                || !"ACTIVE".equals(user.getStatus())) {
            log.warn("登录凭证校验失败: accountFingerprint={}", AccountLoginGuard.fingerprint(username));
            throw new BizException(UserErrorCode.BAD_CREDENTIALS);
        }
        return user;
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public User lockAccount(long userId) {
        User user = lambdaQuery().eq(User::getId, userId).last("FOR UPDATE").one();
        if (user == null) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }
        return user;
    }

    @Override
    @Transactional
    public void changePassword(long userId, String oldPassword, String newPassword) {
        User user = lockAccount(userId);
        if (!"ACTIVE".equals(user.getStatus()) || !passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            throw new BizException(UserErrorCode.BAD_CREDENTIALS);
        }
        lambdaUpdate().eq(User::getId, userId)
                .set(User::getPasswordHash, passwordEncoder.encode(newPassword))
                .set(User::getAuthVersion, Math.addExact(user.getAuthVersion(), 1L)).update(new User());
    }

    @Override
    public UserProfileVO getProfile(long id) {
        User user = getById(id);
        if (user == null) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }
        Counts counts = counterApi.get(CounterTarget.USER, List.of(id)).get(id);
        return userConverter.toProfileVO(user,
                new UserCountsVO(counts.get(CounterMetric.USER_FOLLOWER), counts.get(CounterMetric.USER_FOLLOWING),
                        counts.get(CounterMetric.USER_ARTICLE), counts.get(CounterMetric.USER_LIKE_RECEIVED)));
    }

    @Override
    @Transactional
    public void updateProfile(long userId, UpdateProfileRequest request) {
        // 传入空实体以触发 MyBatis-Plus 的 updated_at 自动填充机制
        lambdaUpdate().set(User::getNickname, request.nickname())
                .set(User::getAvatarUrl, media.resolve(userId,request.avatarMediaId(),"AVATAR"))
                .set(User::getAvatarMediaId,request.avatarMediaId())
                .set(User::getBio, request.bio())
                .eq(User::getId, userId)
                .update(new User());
        briefCache.evict(userId);
    }
}

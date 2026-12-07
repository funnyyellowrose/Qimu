package com.echocyan.qimu.social.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.result.CursorResult;
import com.echocyan.qimu.counter.api.CounterApi;
import com.echocyan.qimu.counter.api.CounterMetric;
import com.echocyan.qimu.counter.api.CounterSource;
import com.echocyan.qimu.counter.api.IdCount;
import com.echocyan.qimu.framework.mq.DomainEventPublisher;
import com.echocyan.qimu.social.SocialErrorCode;
import com.echocyan.qimu.social.api.event.FollowCreatedEvent;
import com.echocyan.qimu.social.api.event.FollowDeletedEvent;
import com.echocyan.qimu.social.entity.Follow;
import com.echocyan.qimu.social.mapper.FollowMapper;
import com.echocyan.qimu.social.service.FollowService;
import com.echocyan.qimu.social.service.FollowerGraph;
import com.echocyan.qimu.social.vo.FollowUserVO;
import com.echocyan.qimu.user.api.UserApi;
import com.echocyan.qimu.user.api.UserBrief;
import com.echocyan.qimu.user.api.UserErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户关注业务服务实现类。
 * <p>
 * 实现 {@link FollowService} 关注业务、{@link FollowerGraph} 图谱拓扑查询以及 {@link CounterSource} 计数对账数据源。
 * 针对并发关注请求通过唯一索引兜底实现幂等入库，保证只有物理数据变更时才增减计数并触发领域事件。
 */
@Service
@RequiredArgsConstructor
public class FollowServiceImpl extends ServiceImpl<FollowMapper, Follow>
        implements FollowService, FollowerGraph, CounterSource, com.echocyan.qimu.social.api.SubscriptionApi {

    private final UserApi userApi;
    private final CounterApi counterApi;
    private final com.echocyan.qimu.framework.projection.ProjectionGate projectionGate;
    private final DomainEventPublisher eventPublisher;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final com.echocyan.qimu.social.service.FollowGraphReader graphReader;
    @org.springframework.beans.factory.annotation.Value("${feed.max-followings:1000}")
    private int maxFollowings;

    private void lockActor(long followerId) {
        jdbc.update("INSERT INTO follow_actor_lock(follower_id) VALUES (?) "
                + "ON DUPLICATE KEY UPDATE follower_id=follow_actor_lock.follower_id",followerId);
        jdbc.queryForObject("SELECT follower_id FROM follow_actor_lock WHERE follower_id=? FOR UPDATE",Long.class,followerId);
    }

    @Override
    @Transactional
    public void follow(long followerId, long authorId) {
        projectionGate.enter();
        requireOtherUser(followerId, authorId);
        lockActor(followerId);
        if (lambdaQuery().eq(Follow::getFollowerId,followerId).eq(Follow::getAuthorId,authorId).last("FOR SHARE").one()!=null) return;
        // 维护门禁已可能建立 RR 快照；拿到用户锁后必须用当前读核对最新关注数。
        if (jdbc.queryForList("SELECT author_id FROM follow WHERE follower_id=? ORDER BY author_id LIMIT ? FOR SHARE",
                Long.class,followerId,maxFollowings).size()>=maxFollowings) {
            throw new BizException(com.echocyan.qimu.common.exception.CommonErrorCode.CONFLICT);
        }
        Follow follow = new Follow();
        follow.setFollowerId(followerId);
        follow.setAuthorId(authorId);
        follow.setNotifyEnabled(false);
        follow.setVersion(0);
        try {
            save(follow);
        } catch (DuplicateKeyException e) {
            // 已存在关注关系（含并发重复请求），静默忽略保持幂等
            return;
        }
        advanceGraphVersion(followerId);
        countFollow(followerId, authorId, 1);
        eventPublisher.publish(new FollowCreatedEvent(followerId, authorId));
    }

    @Override
    @Transactional
    public void unfollow(long followerId, long authorId) {
        projectionGate.enter();
        requireOtherUser(followerId, authorId);
        lockActor(followerId);
        boolean removed =
                lambdaUpdate().eq(Follow::getFollowerId, followerId).eq(Follow::getAuthorId, authorId).remove();
        if (removed) {
            advanceGraphVersion(followerId);
            countFollow(followerId, authorId, -1);
            eventPublisher.publish(new FollowDeletedEvent(followerId, authorId));
        }
    }

    @Override
    public com.echocyan.qimu.social.vo.SubscriptionVO subscription(long followerId,long authorId) {
        Follow row=lambdaQuery().eq(Follow::getFollowerId,followerId).eq(Follow::getAuthorId,authorId).one();
        return subscriptionOf(row);
    }

    private com.echocyan.qimu.social.vo.SubscriptionVO subscriptionOf(Follow row) {
        return row==null ? new com.echocyan.qimu.social.vo.SubscriptionVO(false,false,null,null)
                : new com.echocyan.qimu.social.vo.SubscriptionVO(true,Boolean.TRUE.equals(row.getNotifyEnabled()),
                    row.getNotifyEnabledSince(),row.getVersion());
    }

    @Override @Transactional
    public com.echocyan.qimu.social.vo.SubscriptionVO setSubscription(long followerId,long authorId,boolean enabled,int version) {
        projectionGate.enter();
        lockActor(followerId);
        Follow row=lambdaQuery().eq(Follow::getFollowerId,followerId).eq(Follow::getAuthorId,authorId).last("FOR UPDATE").one();
        if (row==null) throw new BizException(com.echocyan.qimu.common.exception.CommonErrorCode.NOT_FOUND);
        if (row.getVersion()!=version) throw new BizException(com.echocyan.qimu.common.exception.CommonErrorCode.CONFLICT);
        if (Boolean.TRUE.equals(row.getNotifyEnabled())!=enabled) {
            row.setNotifyEnabled(enabled);
            if (enabled) row.setNotifyEnabledSince(com.echocyan.qimu.common.util.DateTimes.now());
            if (!updateById(row)) throw new BizException(com.echocyan.qimu.common.exception.CommonErrorCode.CONFLICT);
        }
        return subscriptionOf(row);
    }

    @Override public long upperFollowerId(long authorId) {
        List<Follow> rows=lambdaQuery().select(Follow::getFollowerId).eq(Follow::getAuthorId,authorId)
                .orderByDesc(Follow::getFollowerId).last("LIMIT 1").list();
        return rows.isEmpty()?0:rows.getFirst().getFollowerId();
    }

    @Override public List<Long> candidates(long authorId,long afterId,long upperId,int limit) {
        if (limit<1 || limit>1000) throw new IllegalArgumentException("订阅批次大小越界");
        return lambdaQuery().select(Follow::getFollowerId).eq(Follow::getAuthorId,authorId)
                .eq(Follow::getNotifyEnabled,true).gt(Follow::getFollowerId,afterId).le(Follow::getFollowerId,upperId)
                .orderByAsc(Follow::getFollowerId).last("LIMIT "+limit).list().stream().map(Follow::getFollowerId).toList();
    }

    @Override public List<Long> lockEligible(long authorId,List<Long> followerIds,java.time.LocalDateTime publishedAt) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("订阅资格锁必须参与投递事务");
        }
        if (followerIds.isEmpty()) return List.of();
        if (followerIds.size()>1000) throw new IllegalArgumentException("订阅批次过大");
        return lambdaQuery().eq(Follow::getAuthorId,authorId).in(Follow::getFollowerId,followerIds.stream().sorted().toList())
                .orderByAsc(Follow::getFollowerId).last("FOR SHARE").list().stream()
                .filter(row -> Boolean.TRUE.equals(row.getNotifyEnabled()) && row.getNotifyEnabledSince()!=null
                    && !row.getNotifyEnabledSince().isAfter(publishedAt)).map(Follow::getFollowerId).toList();
    }

    @Override
    public CursorResult<FollowUserVO> listFollowers(long authorId, Long cursor, int size) {
        return toCursorResult(lambdaQuery().eq(Follow::getAuthorId, authorId)
                .lt(cursor != null, Follow::getId, cursor)
                .orderByDesc(Follow::getId)
                .last("LIMIT " + (size + 1))
                .list(), size, Follow::getFollowerId);
    }

    @Override
    public CursorResult<FollowUserVO> listFollowings(long followerId, Long cursor, int size) {
        return toCursorResult(lambdaQuery().eq(Follow::getFollowerId, followerId)
                .lt(cursor != null, Follow::getId, cursor)
                .orderByDesc(Follow::getId)
                .last("LIMIT " + (size + 1))
                .list(), size, Follow::getAuthorId);
    }

    @Override
    public List<Long> listAllFollowedAuthorIds(long followerId) {
        return graphReader.snapshot(followerId).authors();
    }

    @Override public FollowingSnapshot followedAuthors(long followerId) {return graphReader.snapshot(followerId);}

    @Override public long followingVersion(long followerId) {return graphReader.currentVersion(followerId);}

    private void advanceGraphVersion(long followerId) {
        jdbc.update("UPDATE follow_actor_lock SET graph_version=graph_version+1 WHERE follower_id=?",followerId);
    }

    @Override
    public List<Long> listFollowerIds(long authorId, Long afterFollowerId, int limit) {
        return lambdaQuery().select(Follow::getFollowerId)
                .eq(Follow::getAuthorId, authorId)
                .gt(afterFollowerId != null, Follow::getFollowerId, afterFollowerId)
                .orderByAsc(Follow::getFollowerId)
                .last("LIMIT " + limit)
                .list()
                .stream()
                .map(Follow::getFollowerId)
                .toList();
    }

    @Override
    public Set<Long> listFollowedAuthorIds(long followerId, Collection<Long> authorIds) {
        if (authorIds.isEmpty()) {
            return Set.of();
        }
        return lambdaQuery().select(Follow::getAuthorId)
                .eq(Follow::getFollowerId, followerId)
                .in(Follow::getAuthorId, authorIds)
                .list()
                .stream()
                .map(Follow::getAuthorId)
                .collect(Collectors.toSet());
    }

    @Override
    public long countFollowers(long authorId) {
        return lambdaQuery().eq(Follow::getAuthorId, authorId).count();
    }

    @Override
    public List<IdCount> countFollowersAfter(long afterAuthorId, int limit) {
        return baseMapper.countByAuthor(afterAuthorId, limit);
    }

    @Override
    public Set<CounterMetric> metrics() {
        return Set.of(CounterMetric.USER_FOLLOWER, CounterMetric.USER_FOLLOWING);
    }

    @Override
    public List<IdCount> countAfter(CounterMetric metric, long afterId, int limit) {
        return switch (metric) {
            case USER_FOLLOWER -> countFollowersAfter(afterId, limit);
            case USER_FOLLOWING -> baseMapper.countByFollower(afterId, limit);
            default -> throw new IllegalArgumentException("不负责的计数指标: " + metric);
        };
    }

    /**
     * 将超额拉取（Overfetched）的关注数据转换为游标分页结果，并批量补全目标用户简要信息。
     *
     * @param fetched      拉取到的关注记录（多查 1 条用于下页探测）
     * @param size         期望分页大小
     * @param listedUserId 从关注记录中提取待展示方用户 ID 的映射函数
     * @return 包含用户视图对象及下页游标的分页结果
     */
    private CursorResult<FollowUserVO> toCursorResult(List<Follow> fetched,
                                                      int size,
                                                      Function<Follow, Long> listedUserId) {
        CursorResult<Follow> page = CursorResult.ofOverfetched(fetched, size, Follow::getId);
        if (page.list().isEmpty()) {
            return CursorResult.empty();
        }
        Map<Long, UserBrief> users = userApi.getBriefs(page.list().stream().map(listedUserId).toList());
        return page.map(follow -> new FollowUserVO(users.get(listedUserId.apply(follow)), follow.getCreatedAt()));
    }

    /**
     * 校验关注操作的目标用户（禁止关注自身，且目标用户必须真实存在）。
     *
     * @param followerId 关注人用户 ID
     * @param authorId   被关注作者用户 ID
     */
    private void requireOtherUser(long followerId, long authorId) {
        if (followerId == authorId) {
            throw new BizException(SocialErrorCode.CANNOT_FOLLOW_SELF);
        }
        if (!userApi.exists(authorId)) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }
    }

    /**
     * 同步上报关注变更产生的计数更新（作者粉丝数与当前用户关注数）。
     *
     * @param followerId 关注人用户 ID
     * @param authorId   被关注作者用户 ID
     * @param delta      变更增量（+1 或 -1）
     */
    private void countFollow(long followerId, long authorId, long delta) {
        counterApi.increment(CounterMetric.USER_FOLLOWER, authorId, delta);
        counterApi.increment(CounterMetric.USER_FOLLOWING, followerId, delta);
    }
}

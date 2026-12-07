package com.echocyan.qimu.social.api;

import java.time.LocalDateTime;
import java.util.List;

/** 提醒投递只通过此门面访问关注事实；最终资格查询持共享锁直到调用方事务结束。 */
public interface SubscriptionApi {
    long upperFollowerId(long authorId);
    List<Long> candidates(long authorId,long afterId,long upperId,int limit);
    List<Long> lockEligible(long authorId,List<Long> followerIds,LocalDateTime publishedAt);
}

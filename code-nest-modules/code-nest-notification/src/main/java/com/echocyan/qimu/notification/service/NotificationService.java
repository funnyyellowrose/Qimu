package com.echocyan.qimu.notification.service;

import com.baomidou.mybatisplus.spring.service.IService;
import com.echocyan.qimu.article.api.event.CommentCreatedEvent;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.result.CursorResult;
import com.echocyan.qimu.interaction.api.event.LikeCreatedEvent;
import com.echocyan.qimu.notification.NotificationErrorCode;
import com.echocyan.qimu.notification.entity.Notification;
import com.echocyan.qimu.social.api.event.FollowCreatedEvent;

/**
 * 站内通知业务服务接口。
 * <p>
 * 提供事件通知、私有元数据、详情凭证及精确已读确认。
 */
public interface NotificationService extends IService<Notification> {

    /**
     * 处理点赞事件并生成点赞通知。
     * <p>
     * 通知文章作者；排除给自己的文章点赞；通过去重键保证同一用户对同一文章仅通知一次。
     *
     * @param event 点赞创建事件
     */
    void notifyLike(LikeCreatedEvent event);

    /**
     * 处理评论与回复事件并生成对应通知。
     * <p>
     * 顶层评论通知文章作者，二级回复通知被回复者；排除自评与自回复；评论与回复均不去重。
     *
     * @param event 评论或回复创建事件
     */
    void notifyComment(CommentCreatedEvent event);

    /**
     * 处理关注事件并生成关注通知。
     * <p>
     * 通知被关注人；排除自己关注自己；通过去重键保证同一用户对同一作者仅通知一次。
     *
     * @param event 关注创建事件
     */
    void notifyFollow(FollowCreatedEvent event);

    /**
     * 游标分页查询当前用户的通知列表。
     * <p>
     * 按通知 ID 倒序排列，仅返回 ID、类型、已读状态与时间。
     *
     * @param recipientId 接收人用户 ID
     * @param cursor      上一页最后一条记录的通知 ID（首次查询传入 {@code null}）
     * @param size        每页期望返回数量
     * @return 包含当前页数据及下一页游标的分页结果
     */
    CursorResult<com.echocyan.qimu.notification.vo.NotificationMetadata> listMine(long recipientId, Long cursor, int size);

    /**
     * 判断是否存在未读通知，入口固定显示一个 +1。
     *
     * @param recipientId 接收人用户 ID
     * @return 存在未读返回 true
     */
    boolean hasUnread(long recipientId);

    /**
     * 读取本人通知详情并生成五分钟有效的确认凭证，不自动已读。
     *
     * @param recipientId    接收人用户 ID（必须为通知所属用户）
     * @param notificationId 通知 ID
     * @throws BizException 若通知不存在或不属于当前用户，抛出 {@link NotificationErrorCode#NOTIFICATION_NOT_FOUND}
     */
    com.echocyan.qimu.notification.vo.NotificationDetailVO detail(long recipientId,long notificationId);

    /**
     * 校验本人确切 ID 和阅读凭证后，一次确认至多 100 条；不清理其他未读。
     *
     * @param recipientId 接收人用户 ID
     * @param items 实际读取的通知 ID 和详情凭证
     */
    void confirm(long recipientId,java.util.List<com.echocyan.qimu.notification.dto.ReadConfirmation> items);
}

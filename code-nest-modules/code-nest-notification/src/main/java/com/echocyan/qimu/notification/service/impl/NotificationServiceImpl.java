package com.echocyan.qimu.notification.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.article.api.ArticleApi;
import com.echocyan.qimu.article.api.ArticleBrief;
import com.echocyan.qimu.article.api.CommentBrief;
import com.echocyan.qimu.article.api.event.CommentCreatedEvent;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.result.CursorResult;
import com.echocyan.qimu.interaction.api.event.LikeCreatedEvent;
import com.echocyan.qimu.notification.NotificationErrorCode;
import com.echocyan.qimu.notification.entity.Notification;
import com.echocyan.qimu.notification.entity.NotificationType;
import com.echocyan.qimu.notification.mapper.NotificationMapper;
import com.echocyan.qimu.notification.service.NotificationService;
import com.echocyan.qimu.notification.vo.NotificationVO;
import com.echocyan.qimu.social.api.event.FollowCreatedEvent;
import com.echocyan.qimu.user.api.UserApi;
import com.echocyan.qimu.user.api.UserBrief;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 站内通知业务服务实现类。
 * <p>
 * 通知列表仅返回元数据，私有详情按当前可见性组装，凭证确认只更新确切 ID。
 */
@Service
@RequiredArgsConstructor
public class NotificationServiceImpl extends ServiceImpl<NotificationMapper, Notification>
        implements NotificationService {

    /**
     * 关联内容（文章、评论或回复）已被删除时的占位提示文本。
     */
    private static final String DELETED_CONTENT = "该内容已删除";

    private final UserApi userApi;
    private final ArticleApi articleApi;

    /**
     * 将通知实体与批量查出的触发者、文章及评论数据拼装为 {@link NotificationVO}。
     * <p>
     * 当所属文章已删除时，文章标题及其下属评论摘要均标记为已删除。
     *
     * @param notification 通知实体
     * @param actors       动作触发人信息映射表（userId -> UserBrief）
     * @param articles     关联文章信息映射表（articleId -> ArticleBrief）
     * @param comments     关联评论信息映射表（commentId -> CommentBrief）
     * @return 拼装后的通知视图对象
     */
    private static NotificationVO toVO(Notification notification,
                                       Map<Long, UserBrief> actors,
                                       Map<Long, ArticleBrief> articles,
                                       Map<Long, CommentBrief> comments) {
        ArticleBrief article = null;
        String articleTitle = null;
        if (notification.getArticleId() != null) {
            article = articles.get(notification.getArticleId());
            articleTitle = article == null ? DELETED_CONTENT : article.title();
        }
        String commentSummary = null;
        if (notification.getCommentId() != null) {
            CommentBrief comment = comments.get(notification.getCommentId());
            commentSummary = article == null || comment == null ? DELETED_CONTENT : comment.summary();
        }
        return new NotificationVO(notification.getId(), notification.getType(), actors.get(notification.getActorId()),
                notification.getArticleId(), articleTitle, notification.getCommentId(), commentSummary,
                notification.getIsRead(), notification.getCreatedAt());
    }

    @Override
    public void notifyLike(LikeCreatedEvent event) {
        Notification notification = new Notification();
        notification.setRecipientId(event.authorId());
        notification.setActorId(event.userId());
        notification.setType(NotificationType.LIKE);
        notification.setArticleId(event.articleId());
        notification.setDedupKey("L:" + event.userId() + ":" + event.articleId());
        send(notification);
    }

    @Override
    public void notifyComment(CommentCreatedEvent event) {
        boolean reply = event.rootId() != 0;
        Notification notification = new Notification();
        notification.setRecipientId(reply ? event.replyToUserId() : event.articleAuthorId());
        notification.setActorId(event.userId());
        notification.setType(reply ? NotificationType.REPLY : NotificationType.COMMENT);
        notification.setArticleId(event.articleId());
        notification.setCommentId(event.commentId());
        send(notification);
    }

    @Override
    public void notifyFollow(FollowCreatedEvent event) {
        Notification notification = new Notification();
        notification.setRecipientId(event.authorId());
        notification.setActorId(event.followerId());
        notification.setType(NotificationType.FOLLOW);
        notification.setDedupKey("F:" + event.followerId() + ":" + event.authorId());
        send(notification);
    }

    /**
     * 执行通知入库写入。
     * <p>
     * 包含如下逻辑：
     * <ul>
     *   <li><b>过滤自产自销：</b>触发人与接收人相同时直接跳过。</li>
     *   <li><b>先查后写防争锁：</b>针对存在去重键（{@link Notification#getDedupKey()}）的高频反复操作（如频繁点赞/取关），
     *       先以非锁定普通查询 {@code exists()} 校验。若已存在则直接返回，避免频繁唯一索引冲突导致 InnoDB 加持有至事务结束的共享锁（S 锁）引发并发等待与死锁风险。</li>
     *   <li><b>唯一索引兜底：</b>并发首次写入由底层唯一索引保证绝对去重，捕获 {@link DuplicateKeyException} 并静默忽略。</li>
     * </ul>
     *
     * @param notification 待持久化的通知实体
     */
    private void send(Notification notification) {
        if (notification.getActorId().equals(notification.getRecipientId())) {
            return;
        }
        if (notification.getDedupKey() != null && lambdaQuery().eq(Notification::getDedupKey,
                notification.getDedupKey()).exists()) {
            return;
        }
        notification.setIsRead(false);
        try {
            save(notification);
        } catch (DuplicateKeyException e) {
            // 点赞只在已存在目标通知时确认；其他唯一键冲突仍须交由队列重试。
            if (notification.getType() == NotificationType.LIKE &&
                    !lambdaQuery().eq(Notification::getDedupKey, notification.getDedupKey()).exists()) {
                throw e;
            }
        }
    }

    @Override
    public CursorResult<com.echocyan.qimu.notification.vo.NotificationMetadata> listMine(long recipientId,Long cursor,int size) {
        return CursorResult.ofOverfetched(lambdaQuery().eq(Notification::getRecipientId,recipientId)
                .lt(cursor!=null,Notification::getId,cursor).orderByDesc(Notification::getId)
                .last("LIMIT "+(size+1)).list(),size,Notification::getId)
                .map(row -> new com.echocyan.qimu.notification.vo.NotificationMetadata(row.getId(),row.getType(),
                        row.getIsRead(),row.getCreatedAt()));
    }

    @Override public boolean hasUnread(long recipientId) { return baseMapper.hasUnread(recipientId); }

    private final org.springframework.data.redis.core.StringRedisTemplate redis;

    private String receiptKey(String receipt) {
        return "notification:receipt:"+org.springframework.util.DigestUtils.md5DigestAsHex(
                receipt.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Override public com.echocyan.qimu.notification.vo.NotificationDetailVO detail(long recipientId,long id) {
        Notification row=lambdaQuery().eq(Notification::getId,id).eq(Notification::getRecipientId,recipientId).one();
        if(row==null) throw new BizException(NotificationErrorCode.NOTIFICATION_NOT_FOUND);
        var articles=row.getArticleId()==null ? Map.<Long,ArticleBrief>of() : articleApi.getBriefs(List.of(row.getArticleId()));
        var comments=row.getCommentId()==null ? Map.<Long,CommentBrief>of() : articleApi.getCommentBriefs(List.of(row.getCommentId()));
        String content=row.getArticleId()==null ? null : articleApi.findSnapshot(row.getArticleId())
                .filter(com.echocyan.qimu.article.api.ArticleSnapshot::searchable)
                .map(com.echocyan.qimu.article.api.ArticleSnapshot::content).orElse(null);
        var context=toVO(row,userApi.getBriefs(List.of(row.getActorId())),articles,comments);
        String receipt=java.util.UUID.randomUUID().toString();
        redis.opsForValue().set(receiptKey(receipt),recipientId+":"+id,java.time.Duration.ofMinutes(5));
        return new com.echocyan.qimu.notification.vo.NotificationDetailVO(context,content,receipt);
    }

    @Override @org.springframework.transaction.annotation.Transactional
    public void confirm(long recipientId,List<com.echocyan.qimu.notification.dto.ReadConfirmation> items) {
        if(items.isEmpty() || items.size()>100) throw new BizException(com.echocyan.qimu.common.exception.CommonErrorCode.BAD_REQUEST);
        var ids=items.stream().map(com.echocyan.qimu.notification.dto.ReadConfirmation::id).distinct().toList();
        if(lambdaQuery().eq(Notification::getRecipientId,recipientId).in(Notification::getId,ids).count()!=ids.size()) {
            throw new BizException(NotificationErrorCode.NOTIFICATION_NOT_FOUND);
        }
        for(var item:items) {
            if(!(recipientId+":"+item.id()).equals(redis.opsForValue().get(receiptKey(item.receipt())))) {
                throw new BizException(com.echocyan.qimu.common.exception.CommonErrorCode.BAD_REQUEST);
            }
        }
        lambdaUpdate().set(Notification::getIsRead,true).eq(Notification::getRecipientId,recipientId)
                .in(Notification::getId,ids).update(new Notification());
    }
}

package com.echocyan.qimu.notification.listener;

import com.echocyan.qimu.article.api.event.CommentCreatedEvent;
import com.echocyan.qimu.framework.mq.EventQueues;
import com.echocyan.qimu.framework.mq.IdempotentConsumer;
import com.echocyan.qimu.interaction.api.event.LikeCreatedEvent;
import com.echocyan.qimu.notification.service.NotificationService;
import com.echocyan.qimu.social.api.event.FollowCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.annotation.RabbitHandler;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 站内通知消息队列监听器。
 * <p>
 * 监听 {@value #QUEUE} 队列，消费点赞、评论（含二级回复）及关注等领域事件，转交 {@link NotificationService} 处理；
 * 点赞使用通知表业务唯一键去重，其余事件使用 {@link IdempotentConsumer}。
 */
@Component
@RabbitListener(queues = NotificationListener.QUEUE)
@RequiredArgsConstructor
public class NotificationListener {

    /**
     * 站内通知消费队列名称。
     */
    static final String QUEUE = "notification.create";

    private final NotificationService notificationService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final com.echocyan.qimu.notification.service.DeliveryJobService deliveryJobs;

    @RabbitHandler
    @IdempotentConsumer
    public void onPublished(com.echocyan.qimu.article.api.event.ArticlePublishedEvent event) {
        deliveryJobs.onPublished(event);
    }

    /**
     * 声明通知队列及其与领域事件交换机的绑定关系。
     *
     * @return 队列与绑定的声明集合
     */
    @Bean
    static Declarables notificationQueue() {
        return EventQueues.declare(QUEUE, NotificationListener.class);
    }

    /**
     * 消费点赞创建事件。
     *
     * @param event 点赞创建事件
     */
    @RabbitHandler
    @org.springframework.transaction.annotation.Transactional
    public void onLike(LikeCreatedEvent event, @Header(AmqpHeaders.MESSAGE_ID) String messageId) {
        if (messageId.isBlank()) throw new IllegalArgumentException("点赞消息缺少 ID");
        notificationService.notifyLike(event);
        if(event.trackDelivery()) jdbc.update("DELETE FROM projection_delivery_pending WHERE message_id=? AND consumer=?",
                messageId,QUEUE);
    }

    /**
     * 消费评论或回复创建事件。
     *
     * @param event 评论或回复创建事件
     */
    @RabbitHandler
    @IdempotentConsumer
    public void onComment(CommentCreatedEvent event) {
        notificationService.notifyComment(event);
    }

    /**
     * 消费关注创建事件。
     *
     * @param event 关注创建事件
     */
    @RabbitHandler
    @IdempotentConsumer
    public void onFollow(FollowCreatedEvent event) {
        notificationService.notifyFollow(event);
    }
}

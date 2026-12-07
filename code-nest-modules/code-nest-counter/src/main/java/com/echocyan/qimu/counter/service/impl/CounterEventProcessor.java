package com.echocyan.qimu.counter.service.impl;

import com.echocyan.qimu.counter.event.CounterChangedEvent;
import com.echocyan.qimu.framework.mq.EventQueues;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 计数变更事件消费者。
 *
 * <p>监听并消费 {@link CounterChangedEvent}，通过 Redis Lua 脚本实现更新与去重的原子操作，
 * 避免依赖关系型数据库防重表带来的额外锁开销。
 */
@Component
@RequiredArgsConstructor
class CounterEventProcessor {

    /**
     * 计数更新队列名称。
     */
    static final String QUEUE = "counter.update";

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final RedisCounterStore redisCounterStore;
    private final com.echocyan.qimu.framework.projection.ProjectionGate gate;
    private final io.micrometer.core.instrument.MeterRegistry metrics;
    private final com.echocyan.qimu.framework.mq.MqOutboxMapper outbox;

    /**
     * 声明计数更新专用的 RabbitMQ 队列、交换机及路由绑定。
     *
     * @return AMQP 声明对象集合
     */
    @Bean
    static Declarables counterUpdateQueue() {
        return EventQueues.declareEvents(QUEUE, CounterChangedEvent.class);
    }

    /**
     * 消费计数变更事件。
     *
     * <p>按 {@code messageId:index} 为事件内每项变更生成细粒度去重 Key，
     * 确保因中途异常重试时，已执行成功的变更项不会被重复累加。
     *
     * @param event     计数变更领域事件
     * @param messageId AMQP 消息全局唯一标识
     */
    @org.springframework.transaction.annotation.Transactional
    public void consume(CounterChangedEvent event, String messageId) {
        long epoch = gate.enter();
        if (event.epoch() < epoch) {
            metrics.counter("counter.events.skipped", "reason", "old_epoch").increment();
            return;
        }
        java.time.Instant createdAt=event.createdAt();
        if (createdAt==null && event.epoch()==0) {
            // 旧格式只能从原 Outbox 证明发送时间，不能无期限接受丢失时间元数据的增量。
            try {
                var original=outbox.selectById(Long.parseLong(messageId));
                if (original!=null) createdAt=original.getCreatedAt()
                        .atZone(com.echocyan.qimu.common.util.DateTimes.ZONE).toInstant();
            } catch (NumberFormatException ignored) { }
        }
        if (event.epoch() != epoch || createdAt==null ||
                createdAt.isBefore(java.time.Instant.now().minus(java.time.Duration.ofHours(12)))) {
            metrics.counter("counter.events.rejected", "reason", "unsafe").increment();
            throw new org.springframework.amqp.AmqpRejectAndDontRequeueException("过期计数事件需先从关系事实核对");
        }
        List<CounterChangedEvent.Change> changes = event.changes();
        for (int i = 0; i < changes.size(); i++) {
            CounterChangedEvent.Change change = changes.get(i);
            redisCounterStore.increment(change.metric(), change.targetId(), change.delta(), messageId + ":" + i);
        }
        if(event.trackDelivery()) jdbc.update("DELETE FROM projection_delivery_pending WHERE message_id=? AND consumer=?",
                messageId,QUEUE);
        if(changes.stream().anyMatch(c -> c.metric()==com.echocyan.qimu.counter.api.CounterMetric.ARTICLE_LIKE))
            metrics.timer("ranking.projection.delay").record(java.time.Duration.between(createdAt,java.time.Instant.now()).abs());
    }
}

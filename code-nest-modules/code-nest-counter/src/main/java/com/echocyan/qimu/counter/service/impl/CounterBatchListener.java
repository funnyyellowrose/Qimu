package com.echocyan.qimu.counter.service.impl;

import com.echocyan.qimu.counter.event.CounterChangedEvent;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import com.echocyan.qimu.framework.observability.TraceContext;
import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.amqp.autoconfigure.RabbitProperties;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 事务提交后确认整批，异常时逐条重试和确认。 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "counter.consumer.batch-enabled", havingValue = "true", matchIfMissing = true)
class CounterBatchListener {
    private final CounterEventProcessor processor;
    private final TransactionTemplate tx;
    private final MessageConverter converter;
    private final MessageRecoverer recoverer;
    private final MeterRegistry metrics;
    private final RetryTemplate counterDeliveryRetry;

    @Bean
    static SimpleRabbitListenerContainerFactory counterBatchFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer, ConnectionFactory connection,
            @Value("${counter.consumer.batch-size:16}") int size) {
        if (size < 1 || size > 64) throw new IllegalArgumentException("计数消费批次范围为 1..64");
        var factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connection);
        factory.setAdviceChain(); // 批次失败后由单条恢复路径执行重试。
        factory.setConsumerBatchEnabled(true);
        factory.setBatchListener(true);
        factory.setBatchSize(size);
        factory.setReceiveTimeout(10L);
        factory.setBatchReceiveTimeout(10L);
        return factory;
    }

    @Bean
    static RetryTemplate counterDeliveryRetry(RabbitProperties properties) {
        var retry = properties.getListener().getSimple().getRetry();
        return new RetryTemplate(RetryPolicy.builder().maxRetries(retry.isEnabled() ? retry.getMaxRetries() : 0)
                .delay(retry.getInitialInterval()).multiplier(retry.getMultiplier()).maxDelay(retry.getMaxInterval()).build());
    }

    @RabbitListener(queues = CounterEventProcessor.QUEUE, containerFactory = "counterBatchFactory", ackMode = "MANUAL")
    public void consume(List<Message> messages, Channel channel) throws IOException {
        metrics.summary("counter.consumer.batch.size").record(messages.size());
        try {
            tx.executeWithoutResult(status -> messages.forEach(this::apply));
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof BizException business && business.getErrorCode() == CommonErrorCode.MAINTENANCE) {
                    channel.basicNack(messages.getLast().getMessageProperties().getDeliveryTag(), true, true);
                    return;
                }
            }
            metrics.counter("counter.consumer.batch.fallback").increment();
            for (Message message : messages) consumeSeparately(message, channel);
            return;
        }
        channel.basicAck(messages.getLast().getMessageProperties().getDeliveryTag(), true);
        if (log.isInfoEnabled()) messages.forEach(this::logConsumed);
    }

    private void consumeSeparately(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        try {
            counterDeliveryRetry.invoke(() -> apply(message));
        } catch (RuntimeException failure) {
            try {
                recoverer.recover(message, failure);
            } catch (ImmediateRequeueAmqpException maintenance) {
                channel.basicReject(tag, true);
                return;
            } catch (AmqpRejectAndDontRequeueException exhausted) {
                channel.basicReject(tag, false);
                return;
            }
            throw new IllegalStateException("消息恢复器没有给出处理结果", failure);
        }
        channel.basicAck(tag, false);
        if (log.isInfoEnabled()) logConsumed(message);
    }

    private void apply(Message message) {
        var properties = message.getMessageProperties();
        String id = properties.getMessageId();
        if (id == null || id.isBlank()) throw new IllegalArgumentException("计数消息缺少 ID");
        try (var trace = TraceContext.open(traceId(message))) {
            processor.consume((CounterChangedEvent) converter.fromMessage(message), id);
        }
    }

    private void logConsumed(Message message) {
        try (var trace = TraceContext.open(traceId(message))) {
            log.info("mq.consumed messageId={} queue={}", message.getMessageProperties().getMessageId(), CounterEventProcessor.QUEUE);
        }
    }

    private String traceId(Message message) {
        var properties = message.getMessageProperties();
        Object header = properties.getHeader("traceId");
        return header instanceof String s ? s : TraceContext.legacy(properties.getMessageId());
    }
}

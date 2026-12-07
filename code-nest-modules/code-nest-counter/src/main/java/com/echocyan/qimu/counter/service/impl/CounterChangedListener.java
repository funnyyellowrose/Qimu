package com.echocyan.qimu.counter.service.impl;

import com.echocyan.qimu.counter.event.CounterChangedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/** 保留原来的单条消费方式，供回退与对照。 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "counter.consumer.batch-enabled", havingValue = "false")
class CounterChangedListener {
    private final CounterEventProcessor processor;

    @RabbitListener(queues = CounterEventProcessor.QUEUE)
    public void consume(CounterChangedEvent event, @Header(AmqpHeaders.MESSAGE_ID) String id) {
        processor.consume(event, id);
    }
}

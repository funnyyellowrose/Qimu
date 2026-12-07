package com.echocyan.qimu.counter.service.impl;

import com.echocyan.qimu.framework.projection.ProjectionGate;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.Arrays;

/** 维护期间暂停精确计数消费者，恢复后只启动由本组件暂停的容器。 */
@Component
@RequiredArgsConstructor
class CounterConsumerControl {
    private final ProjectionGate gate;
    private final RabbitListenerEndpointRegistry listeners;
    private boolean paused;

    @Scheduled(fixedDelay=500)
    void update() {
        boolean recovering=!"RUNNING".equals(gate.state().state());
        listeners.getListenerContainers().forEach(container -> {
            if (container instanceof AbstractMessageListenerContainer listener
                    && Arrays.asList(listener.getQueueNames()).contains("counter.update")) {
                if (recovering && listener.isRunning()) {listener.stop();paused=true;}
                else if (!recovering && paused) {listener.start();paused=false;}
            }
        });
    }
}

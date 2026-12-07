package com.echocyan.qimu.framework.mybatis;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.resilience.annotation.EnableResilientMethods;
import org.springframework.resilience.retry.MethodRetryEvent;
import org.springframework.core.retry.RetryException;

/** 重试置于事务拦截器外，每次失败先完整回滚，再开启新的事务。 */
@Configuration(proxyBeanMethods=false)
@EnableResilientMethods(proxyTargetClass=true,order=Ordered.LOWEST_PRECEDENCE-1)
@Slf4j
public class TransactionRetryConfig {
    private final Counter failedAttempts;
    private final Counter exhausted;
    public TransactionRetryConfig(MeterRegistry metrics) {
        failedAttempts=metrics.counter("database.deadlocks.failed.attempts");
        exhausted=metrics.counter("database.deadlocks.exhausted");
    }
    @EventListener
    public void retry(MethodRetryEvent event) {
        Throwable failure=event.getFailure();
        if(failure instanceof RetryException retries)failure=retries.getCause();
        if(!(failure instanceof DeadlockLoserDataAccessException))return;
        (event.isRetryAborted()?exhausted:failedAttempts).increment();
        log.warn("database.deadlock operation={} exhausted={}",event.getMethod().getName(),event.isRetryAborted());
    }
}

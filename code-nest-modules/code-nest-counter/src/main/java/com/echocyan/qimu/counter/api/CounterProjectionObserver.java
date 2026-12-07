package com.echocyan.qimu.counter.api;

/** 幂等投影回调；可能重试，接收者必须按 epoch/version 防止旧状态覆盖。 */
public interface CounterProjectionObserver {
    void changed(CounterMetric metric,long id,long value,long epoch,long version);
}

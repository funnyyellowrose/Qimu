package com.echocyan.qimu.counter.service;

import com.echocyan.qimu.framework.projection.ProjectionGate;

/** 每次推进一个持久阶段，中断后继续调用 advance。 */
public interface CounterRecoveryService {
    ProjectionGate.State status(long operatorId);
    long start(long operatorId);
    ProjectionGate.State advance(long operatorId);
    void retire(long operatorId, String instanceId);
}

package com.echocyan.qimu.notification.service;

/** 测试可控制批次交错，生产不配置观察者。 */
public interface DeliveryWorkObserver {
    void reached(String stage,long jobId);
}

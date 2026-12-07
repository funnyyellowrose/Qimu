package com.echocyan.qimu.counter.service.impl;

/** 测试可注册实现，在精确边界模拟进程退出；正式环境无实现，不提供远程故障入口。 */
public interface CounterWorkObserver {
    void reached(String stage, long id);
}

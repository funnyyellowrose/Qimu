package com.echocyan.qimu.counter.api;
import java.util.List;

/** 点赞排名与计数在同一次原子操作中投影；候选仍须经过内容模块的权威门禁。 */
public interface CounterRankingApi {
    record Entry(long articleId,long score) { }
    record Snapshot(List<Entry> entries,long updatedAt,boolean degraded) { }
    void setEligibility(long articleId,boolean eligible,int visibilityVersion);
    Snapshot top(int limit);
}

package com.echocyan.qimu.counter.api;
import java.util.List;

/** 内容模块提供主库资格，包含软删除条目以保留版本栅栏。 */
public interface RankingEligibilitySource {
    record Eligibility(long articleId,boolean eligible,int version) { }
    List<Eligibility> after(long id,int limit);
}

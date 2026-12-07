package com.echocyan.qimu.interaction.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.counter.api.CounterMetric;
import com.echocyan.qimu.counter.api.CounterSource;
import com.echocyan.qimu.counter.api.IdCount;
import com.echocyan.qimu.interaction.entity.ArticleLike;
import com.echocyan.qimu.interaction.mapper.ArticleLikeMapper;
import com.echocyan.qimu.interaction.service.ArticleLikeService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/** 已提交的点赞明细，仅供计数对账和重建。 */
@Service
public class ArticleLikeServiceImpl extends ServiceImpl<ArticleLikeMapper, ArticleLike>
        implements ArticleLikeService, CounterSource {
    @Override
    public Set<CounterMetric> metrics() {
        return Set.of(CounterMetric.ARTICLE_LIKE, CounterMetric.USER_LIKE_RECEIVED);
    }

    @Override
    public List<IdCount> countAfter(CounterMetric metric, long afterId, int limit) {
        return switch (metric) {
            case ARTICLE_LIKE -> baseMapper.countByArticle(afterId, limit);
            case USER_LIKE_RECEIVED -> baseMapper.countByAuthor(afterId, limit);
            default -> throw new IllegalArgumentException("不负责的计数指标: " + metric);
        };
    }

}

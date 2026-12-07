package com.echocyan.qimu.interaction.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.article.api.ArticleApi;
import com.echocyan.qimu.article.api.ArticleItem;
import com.echocyan.qimu.common.result.CursorResult;
import com.echocyan.qimu.counter.api.CounterApi;
import com.echocyan.qimu.counter.api.CounterMetric;
import com.echocyan.qimu.counter.api.CounterSource;
import com.echocyan.qimu.counter.api.IdCount;
import com.echocyan.qimu.interaction.entity.Favorite;
import com.echocyan.qimu.interaction.mapper.FavoriteMapper;
import com.echocyan.qimu.interaction.service.FavoriteService;
import com.echocyan.qimu.interaction.vo.FavoriteVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 文章收藏服务实现类。
 *
 * <p>基于关系表唯一键保障收藏与取消收藏的幂等性；联动 {@link CounterApi} 更新收藏数指标，
 * 并实现 {@link CounterSource} 供计数对账系统重新统计。
 */
@Service
@RequiredArgsConstructor
public class FavoriteServiceImpl extends ServiceImpl<FavoriteMapper, Favorite>
        implements FavoriteService, CounterSource {

    private final PublishedArticles publishedArticles;
    private final ArticleApi articleApi;
    private final CounterApi counterApi;
    private final com.echocyan.qimu.framework.projection.ProjectionGate projectionGate;

    @Override
    @Retryable(includes=DeadlockLoserDataAccessException.class,maxRetries=5,delay=10,jitter=10,multiplier=2,maxDelay=100,timeout=1000)
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void favorite(long userId, long articleId) {
        projectionGate.enter();
        publishedArticles.require(articleId);
        Favorite favorite=new Favorite();favorite.setUserId(userId);favorite.setArticleId(articleId);
        try {save(favorite);} catch(DuplicateKeyException duplicate) {return;}
        counterApi.increment(CounterMetric.ARTICLE_FAVORITE, articleId, 1);
    }

    @Override
    @Retryable(includes=DeadlockLoserDataAccessException.class,maxRetries=5,delay=10,jitter=10,multiplier=2,maxDelay=100,timeout=1000)
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void unfavorite(long userId, long articleId) {
        projectionGate.enter();
        boolean removed = lambdaUpdate().eq(Favorite::getUserId, userId).eq(Favorite::getArticleId, articleId).remove();
        if (removed) {
            counterApi.increment(CounterMetric.ARTICLE_FAVORITE, articleId, -1);
        }
    }

    @Override
    public CursorResult<FavoriteVO> listMine(long userId, Long cursor, int size) {
        CursorResult<Favorite> page = CursorResult.ofOverfetched(lambdaQuery().eq(Favorite::getUserId, userId)
                .lt(cursor != null, Favorite::getId, cursor)
                .orderByDesc(Favorite::getId)
                .last("LIMIT " + (size + 1))
                .list(), size, Favorite::getId);
        if (page.list().isEmpty()) {
            return CursorResult.empty();
        }
        Map<Long, ArticleItem> items =
                articleApi.listPublishedItems(page.list().stream().map(Favorite::getArticleId).toList())
                        .stream()
                        .collect(Collectors.toMap(ArticleItem::id, Function.identity()));
        List<FavoriteVO> list = page.list()
                .stream()
                .filter(favorite -> items.containsKey(favorite.getArticleId()))
                .map(favorite -> new FavoriteVO(items.get(favorite.getArticleId()), favorite.getCreatedAt()))
                .toList();
        return new CursorResult<>(list, page.nextCursor(), page.hasMore());
    }

    @Override
    public Set<CounterMetric> metrics() {
        return Set.of(CounterMetric.ARTICLE_FAVORITE);
    }

    @Override
    public List<IdCount> countAfter(CounterMetric metric, long afterId, int limit) {
        return baseMapper.countByArticle(afterId, limit);
    }

    @Override
    public Set<Long> listFavoritedArticleIds(long userId, Collection<Long> articleIds) {
        if (articleIds.isEmpty()) {
            return Set.of();
        }
        return lambdaQuery().select(Favorite::getArticleId)
                .eq(Favorite::getUserId, userId)
                .in(Favorite::getArticleId, articleIds)
                .list()
                .stream()
                .map(Favorite::getArticleId)
                .collect(Collectors.toSet());
    }
}
